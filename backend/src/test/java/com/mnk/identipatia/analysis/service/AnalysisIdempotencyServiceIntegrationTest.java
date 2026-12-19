package com.mnk.identipatia.analysis.service;

import com.mnk.identipatia.provisioning.e.EIsolatedDatabase;
import com.mnk.identipatia.provisioning.e.EV18Fixtures;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.junit.jupiter.api.AfterEach;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.mnk.identipatia.analysis.model.AnalysisInputType;
import com.mnk.identipatia.exception.ApiException;
import com.mnk.identipatia.model.StandardSession;
import com.mnk.identipatia.model.StandardSessionStatus;
import com.mnk.identipatia.model.User;
import com.mnk.identipatia.repository.StandardSessionRepository;
import com.mnk.identipatia.repository.UserRepository;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.test.context.ActiveProfiles;

import java.util.List;
import java.time.Instant;
import java.nio.charset.StandardCharsets;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@SpringBootTest(properties = {
        "app.analysis.worker-enabled=false",
        "app.analysis.admission.enabled=true"
})
@ActiveProfiles("test")
@org.junit.jupiter.api.parallel.ResourceLock("IDENTIPAT_E_PORT")
@org.junit.jupiter.api.parallel.Execution(org.junit.jupiter.api.parallel.ExecutionMode.SAME_THREAD)
@org.springframework.test.annotation.DirtiesContext(classMode = org.springframework.test.annotation.DirtiesContext.ClassMode.AFTER_EACH_TEST_METHOD)
class AnalysisIdempotencyServiceIntegrationTest {

    private static EIsolatedDatabase database;
    private static final java.util.concurrent.atomic.AtomicInteger SCENARIO =
            new java.util.concurrent.atomic.AtomicInteger();

    @DynamicPropertySource
    static void provision(DynamicPropertyRegistry registry) throws Exception {
        database = EIsolatedDatabase.open("idempotency_service_" + SCENARIO.incrementAndGet());
        database.register(registry);
    }

    @AfterEach
    void closeDatabase() {
        if (database != null) { database.close(); database = null; }
    }

    private EV18Fixtures fixtures() { return new EV18Fixtures(database); }

    @Autowired AnalysisIdempotencyService idempotencyService;
    @Autowired AnalysisAdmissionService admissionService;
    @Autowired UserRepository userRepository;
    @Autowired StandardSessionRepository sessionRepository;
    @Autowired JdbcTemplate jdbc;
    @Autowired ObjectMapper objectMapper;

    @Test
    void acceptedRequestReplaysOriginalResponseWithoutAnotherAdmission() {
        AnalysisAccessContext access = AnalysisAccessContext.admin(user());
        String key = UUID.randomUUID().toString();
        String description = "Descripción técnica original suficientemente extensa.";
        String digest = idempotencyService.fingerprintText(description);
        var claim = idempotencyService.claimOrReplay(access, key, AnalysisInputType.TEXT, digest);
        var reservation = admissionService.reserve(access, AnalysisInputType.TEXT);

        var created = admissionService.confirm(reservation, claim, access, AnalysisInputType.TEXT,
                description, description, objectMapper.createObjectNode(), null);
        var replay = idempotencyService.claimOrReplay(access, key, AnalysisInputType.TEXT, digest);

        assertThat(replay.replayed()).isTrue();
        assertThat(replay.replay()).isEqualTo(created);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM \"USR_IDENTIPAT_IA\".\"TT_ANALISIS\"", Integer.class)).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM \"USR_IDENTIPAT_IA\".\"TT_ENTRADA_ANALISIS\"", Integer.class)).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM \"USR_IDENTIPAT_IA\".\"TT_ADMISION_ANALISIS\"", Integer.class)).isEqualTo(1);
        assertThat(jdbc.queryForObject(
                "SELECT \"VC_ESTADO\" FROM \"USR_IDENTIPAT_IA\".\"TE_IDEMPOTENCIA_ANALISIS\" WHERE \"UU_ID_IDEMPOTENCIA\" = ?",
                String.class, claim.idempotencyId())).isEqualTo("ACCEPTED");
        assertThat(jdbc.queryForObject(
                "SELECT \"VC_HASH_CLAVE\" FROM \"USR_IDENTIPAT_IA\".\"TE_IDEMPOTENCIA_ANALISIS\" WHERE \"UU_ID_IDEMPOTENCIA\" = ?",
                String.class, claim.idempotencyId())).doesNotContain(key);
    }

    @Test
    void sameKeyWithDifferentPayloadConflictsAndDifferentUsersRemainIsolated() {
        String key = UUID.randomUUID().toString();
        AnalysisAccessContext first = AnalysisAccessContext.admin(user());
        AnalysisAccessContext second = AnalysisAccessContext.admin(user());
        String firstDigest = idempotencyService.fingerprintText("Primera descripción suficientemente extensa.");
        String secondDigest = idempotencyService.fingerprintText("Segunda descripción suficientemente extensa.");

        idempotencyService.claimOrReplay(first, key, AnalysisInputType.TEXT, firstDigest);
        assertThatThrownBy(() -> idempotencyService.claimOrReplay(
                first, key, AnalysisInputType.TEXT, secondDigest))
                .isInstanceOfSatisfying(ApiException.class,
                        exception -> assertThat(exception.getCode()).isEqualTo("IDEMPOTENCY_KEY_CONFLICT"));
        assertThat(idempotencyService.claimOrReplay(
                second, key, AnalysisInputType.TEXT, firstDigest).claimed()).isTrue();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM \"USR_IDENTIPAT_IA\".\"TE_IDEMPOTENCIA_ANALISIS\"", Integer.class))
                .isEqualTo(2);
    }

    @Test
    void acceptedReplayIsScopedToTheSameStandardSession() {
        User standard = standardUser();
        AnalysisAccessContext firstSession = AnalysisAccessContext.standard(standard, session(standard));
        AnalysisAccessContext secondSession = AnalysisAccessContext.standard(standard, session(standard));
        String key = UUID.randomUUID().toString();
        String description = "Descripción STANDARD suficientemente extensa para validar sesiones.";
        String digest = idempotencyService.fingerprintText(description);
        var claim = idempotencyService.claimOrReplay(
                firstSession, key, AnalysisInputType.TEXT, digest);
        UUID analysisId = acceptedLegacyStandardAnalysis(firstSession);
        idempotencyService.accept(claim, analysisId);

        var replay = idempotencyService.claimOrReplay(
                firstSession, key, AnalysisInputType.TEXT, digest);
        var isolatedClaim = idempotencyService.claimOrReplay(
                secondSession, key, AnalysisInputType.TEXT, digest);

        assertThat(replay.replayed()).isTrue();
        assertThat(replay.replay().analysisId()).isEqualTo(analysisId);
        assertThat(isolatedClaim.claimed()).isTrue();
        assertThat(isolatedClaim.idempotencyId()).isNotEqualTo(claim.idempotencyId());
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM \"USR_IDENTIPAT_IA\".\"TE_IDEMPOTENCIA_ANALISIS\"", Integer.class))
                .isEqualTo(2);
    }

    @Test
    void concurrentClaimsAcrossConnectionsAllowExactlyOneOwner() throws Exception {
        AnalysisAccessContext access = AnalysisAccessContext.admin(user());
        String key = UUID.randomUUID().toString();
        String digest = idempotencyService.fingerprintText("Descripción concurrente suficientemente extensa.");
        CountDownLatch ready = new CountDownLatch(2);
        CountDownLatch start = new CountDownLatch(1);

        try (var pool = Executors.newFixedThreadPool(2)) {
            Future<Object> one = pool.submit(() -> claimOutcome(ready, start, access, key, digest));
            Future<Object> two = pool.submit(() -> claimOutcome(ready, start, access, key, digest));
            assertThat(ready.await(10, TimeUnit.SECONDS)).isTrue();
            start.countDown();
            List<Object> outcomes = List.of(one.get(10, TimeUnit.SECONDS), two.get(10, TimeUnit.SECONDS));

            assertThat(outcomes.stream().filter(AnalysisIdempotencyService.Claim.class::isInstance)).hasSize(1);
            assertThat(outcomes.stream().filter(ApiException.class::isInstance)
                    .map(ApiException.class::cast).map(ApiException::getCode))
                    .containsExactly("IDEMPOTENCY_REQUEST_IN_PROGRESS");
        }
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM \"USR_IDENTIPAT_IA\".\"TE_IDEMPOTENCIA_ANALISIS\"", Integer.class))
                .isEqualTo(1);
    }

    @Test
    void expiredClaimCanBeRecoveredAndFencesLateOwner() {
        AnalysisAccessContext access = AnalysisAccessContext.admin(user());
        String key = UUID.randomUUID().toString();
        String description = "Descripción recuperable suficientemente extensa.";
        String digest = idempotencyService.fingerprintText(description);
        var oldClaim = idempotencyService.claimOrReplay(access, key, AnalysisInputType.TEXT, digest);
        jdbc.update("""
                UPDATE "USR_IDENTIPAT_IA"."TE_IDEMPOTENCIA_ANALISIS"
                SET "DT_EXPIRACION_CLAIM" = clock_timestamp() - interval '1 second',
                    "VC_USR_UPD"=?, "DT_FECHA_UPD"=clock_timestamp(), "VC_HOST_UPD"=?
                WHERE "UU_ID_IDEMPOTENCIA" = ?
                """, fixtures().admin().actor(), fixtures().admin().host(), oldClaim.idempotencyId());
        var recovered = idempotencyService.claimOrReplay(access, key, AnalysisInputType.TEXT, digest);
        var reservation = admissionService.reserve(access, AnalysisInputType.TEXT);

        assertThat(recovered.idempotencyId()).isEqualTo(oldClaim.idempotencyId());
        assertThat(recovered.claimToken()).isNotEqualTo(oldClaim.claimToken());
        assertThatThrownBy(() -> admissionService.confirm(
                reservation, oldClaim, access, AnalysisInputType.TEXT,
                description, description, objectMapper.createObjectNode(), null))
                .isInstanceOfSatisfying(ApiException.class,
                        exception -> assertThat(exception.getCode())
                                .isEqualTo("IDEMPOTENCY_REQUEST_IN_PROGRESS"));
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM \"USR_IDENTIPAT_IA\".\"TT_ANALISIS\"", Integer.class)).isZero();
        assertThat(jdbc.queryForObject("SELECT \"VC_ESTADO\" FROM \"USR_IDENTIPAT_IA\".\"TT_ADMISION_ANALISIS\" WHERE \"UU_ID_ADMISION\" = ?",
                String.class, reservation.admissionId())).isEqualTo("RESERVED");

        var created = admissionService.confirm(
                reservation, recovered, access, AnalysisInputType.TEXT,
                description, description, objectMapper.createObjectNode(), null);
        assertThat(created.analysisId()).isNotNull();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM \"USR_IDENTIPAT_IA\".\"TT_ANALISIS\"", Integer.class)).isEqualTo(1);
    }

    @Test
    void recoveredClaimRefreshesRetentionBeyondItsNewLease() {
        AnalysisAccessContext access = AnalysisAccessContext.admin(user());
        String key = UUID.randomUUID().toString();
        String digest = idempotencyService.fingerprintText(
                "Descripción recuperable con renovación temporal segura.");
        var first = idempotencyService.claimOrReplay(access, key, AnalysisInputType.TEXT, digest);
        jdbc.update("""
                UPDATE "USR_IDENTIPAT_IA"."TE_IDEMPOTENCIA_ANALISIS"
                SET "DT_EXPIRACION_CLAIM" = clock_timestamp() - interval '1 second',
                    "VC_USR_UPD"=?, "DT_FECHA_UPD"=clock_timestamp(), "VC_HOST_UPD"=?
                WHERE "UU_ID_IDEMPOTENCIA" = ?
                """, fixtures().admin().actor(), fixtures().admin().host(), first.idempotencyId());

        var recovered = idempotencyService.claimOrReplay(access, key, AnalysisInputType.TEXT, digest);

        assertThat(recovered.claimToken()).isNotEqualTo(first.claimToken());
        assertThat(jdbc.queryForObject("""
                SELECT "DT_EXPIRACION_CLAIM" < "DT_FECHA_EXPIRACION"
                FROM "USR_IDENTIPAT_IA"."TE_IDEMPOTENCIA_ANALISIS"
                WHERE "UU_ID_IDEMPOTENCIA" = ?
                """, Boolean.class, first.idempotencyId())).isTrue();
    }

    @Test
    void purgeNeverDeletesAnInProgressClaimWhoseLeaseIsStillValid() {
        AnalysisAccessContext access = AnalysisAccessContext.admin(user());
        String digest = idempotencyService.fingerprintText(
                "Descripción con claim vigente que la purga debe conservar.");
        var active = idempotencyService.claimOrReplay(
                access, UUID.randomUUID().toString(), AnalysisInputType.TEXT, digest);
        fixtures().dropClaimRetentionConstraint();
        try {
            jdbc.update("""
                    UPDATE "USR_IDENTIPAT_IA"."TE_IDEMPOTENCIA_ANALISIS"
                    SET "DT_FECHA_EXPIRACION" = clock_timestamp() - interval '1 hour',
                        "DT_EXPIRACION_CLAIM" = clock_timestamp() + interval '1 hour',
                        "VC_USR_UPD"=?, "DT_FECHA_UPD"=clock_timestamp(), "VC_HOST_UPD"=?
                    WHERE "UU_ID_IDEMPOTENCIA" = ?
                    """, fixtures().admin().actor(), fixtures().admin().host(), active.idempotencyId());

            idempotencyService.claimOrReplay(
                    access, UUID.randomUUID().toString(), AnalysisInputType.TEXT, digest);

            assertThat(jdbc.queryForObject("""
                    SELECT COUNT(*) FROM "USR_IDENTIPAT_IA"."TE_IDEMPOTENCIA_ANALISIS" WHERE "UU_ID_IDEMPOTENCIA" = ?
                    """, Integer.class, active.idempotencyId())).isEqualTo(1);
        } finally {
            jdbc.update("""
                    UPDATE "USR_IDENTIPAT_IA"."TE_IDEMPOTENCIA_ANALISIS"
                    SET "DT_FECHA_EXPIRACION" = "DT_EXPIRACION_CLAIM" + interval '1 hour',
                        "VC_USR_UPD"=?, "DT_FECHA_UPD"=clock_timestamp(), "VC_HOST_UPD"=?
                    WHERE "VC_ESTADO" = 'IN_PROGRESS' AND "DT_EXPIRACION_CLAIM" >= "DT_FECHA_EXPIRACION"
                    """, fixtures().admin().actor(), fixtures().admin().host());
            fixtures().restoreClaimRetentionConstraint();
        }
    }

    @Test
    void databaseRejectsAClaimLeaseOutsideItsRetentionWindow() {
        AnalysisAccessContext access = AnalysisAccessContext.admin(user());
        var claim = idempotencyService.claimOrReplay(
                access, UUID.randomUUID().toString(), AnalysisInputType.TEXT,
                idempotencyService.fingerprintText(
                        "Descripción para validar el constraint temporal de PostgreSQL."));

        assertThatThrownBy(() -> jdbc.update("""
                UPDATE "USR_IDENTIPAT_IA"."TE_IDEMPOTENCIA_ANALISIS"
                SET "DT_FECHA_EXPIRACION" = "DT_EXPIRACION_CLAIM",
                    "VC_USR_UPD"=?, "DT_FECHA_UPD"=clock_timestamp(), "VC_HOST_UPD"=?
                WHERE "UU_ID_IDEMPOTENCIA" = ?
                """, fixtures().admin().actor(), fixtures().admin().host(), claim.idempotencyId()))
                .isInstanceOf(DataIntegrityViolationException.class);
    }

    @Test
    void releasedClaimCanBeReclaimedButNeverByAChangedPayload() {
        AnalysisAccessContext access = AnalysisAccessContext.admin(user());
        String key = UUID.randomUUID().toString();
        String digest = idempotencyService.fingerprintText("Descripción liberada suficientemente extensa.");
        var first = idempotencyService.claimOrReplay(access, key, AnalysisInputType.TEXT, digest);

        idempotencyService.release(first);
        var second = idempotencyService.claimOrReplay(access, key, AnalysisInputType.TEXT, digest);

        assertThat(second.idempotencyId()).isEqualTo(first.idempotencyId());
        assertThat(second.claimToken()).isNotEqualTo(first.claimToken());
        assertThatThrownBy(() -> idempotencyService.claimOrReplay(
                access, key, AnalysisInputType.PDF,
                idempotencyService.fingerprintFile(
                        AnalysisInputType.PDF, "application/pdf", "%PDF-test".getBytes())))
                .isInstanceOfSatisfying(ApiException.class,
                        exception -> assertThat(exception.getCode()).isEqualTo("IDEMPOTENCY_KEY_CONFLICT"));
    }

    @Test
    void idempotencyAcceptanceFailureRollsBackAnalysisInputAndAdmissionTogether() {
        AnalysisAccessContext access = AnalysisAccessContext.admin(user());
        String description = "Descripción para comprobar el rollback atómico completo.";
        var claim = idempotencyService.claimOrReplay(
                access, UUID.randomUUID().toString(), AnalysisInputType.TEXT,
                idempotencyService.fingerprintText(description));
        var reservation = admissionService.reserve(access, AnalysisInputType.TEXT);
        fixtures().installIdempotencyFailureTrigger();
        try {
            assertThatThrownBy(() -> admissionService.confirm(
                    reservation, claim, access, AnalysisInputType.TEXT,
                    description, description, objectMapper.createObjectNode(), null))
                    .isInstanceOf(RuntimeException.class);

            assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM \"USR_IDENTIPAT_IA\".\"TT_ANALISIS\"", Integer.class)).isZero();
            assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM \"USR_IDENTIPAT_IA\".\"TT_ENTRADA_ANALISIS\"", Integer.class)).isZero();
            assertThat(jdbc.queryForObject("SELECT \"VC_ESTADO\" FROM \"USR_IDENTIPAT_IA\".\"TT_ADMISION_ANALISIS\" WHERE \"UU_ID_ADMISION\" = ?",
                    String.class, reservation.admissionId())).isEqualTo("RESERVED");
            assertThat(jdbc.queryForObject(
                    "SELECT \"VC_ESTADO\" FROM \"USR_IDENTIPAT_IA\".\"TE_IDEMPOTENCIA_ANALISIS\" WHERE \"UU_ID_IDEMPOTENCIA\" = ?",
                    String.class, claim.idempotencyId())).isEqualTo("IN_PROGRESS");
        } finally {
            fixtures().removeIdempotencyFailureTrigger();
            admissionService.release(reservation);
            idempotencyService.release(claim);
        }
    }

    @Test
    void invalidOrMissingRequiredKeysFailBeforePersistence() {
        AnalysisAccessContext access = AnalysisAccessContext.admin(user());
        String digest = idempotencyService.fingerprintText("Descripción suficientemente extensa.");

        assertThatThrownBy(() -> idempotencyService.claimOrReplay(
                access, "not-a-uuid", AnalysisInputType.TEXT, digest))
                .isInstanceOfSatisfying(ApiException.class,
                        exception -> assertThat(exception.getCode()).isEqualTo("INVALID_IDEMPOTENCY_KEY"));
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM \"USR_IDENTIPAT_IA\".\"TE_IDEMPOTENCIA_ANALISIS\"", Integer.class))
                .isZero();
    }

    private Object claimOutcome(
            CountDownLatch ready,
            CountDownLatch start,
            AnalysisAccessContext access,
            String key,
            String digest) {
        ready.countDown();
        try {
            if (!start.await(10, TimeUnit.SECONDS)) {
                throw new IllegalStateException("Concurrent claim start timed out");
            }
            return idempotencyService.claimOrReplay(access, key, AnalysisInputType.TEXT, digest);
        } catch (ApiException exception) {
            return exception;
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(exception);
        }
    }

    private User user() {
        User user = new User();
        user.setDoi("IDEMP-" + UUID.randomUUID());
        user.setDoiType("DNI");
        user.setUserType("ADMIN");
        user.setStatus("A");
        return userRepository.saveAndFlush(fixtures().inserted(user));
    }

    private User standardUser() {
        User user = new User();
        user.setDoi("STANDARD-" + UUID.randomUUID());
        user.setDoiType("DNI");
        user.setUserType("STANDARD");
        user.setStatus("A");
        return userRepository.saveAndFlush(fixtures().registered(user));
    }

    private StandardSession session(User user) {
        Instant now = Instant.now();
        StandardSession session = new StandardSession();
        session.setSessionId(UUID.randomUUID());
        session.setUser(user);
        session.setTokenHash(UUID.randomUUID().toString().getBytes(StandardCharsets.UTF_8));
        session.setStatus(StandardSessionStatus.ACTIVE);
        session.setCreatedAt(now);
        session.setLastActivityAt(now);
        session.setExpiresAt(now.plusSeconds(1_800));
        session.setAbsoluteExpiresAt(now.plusSeconds(28_800));
        return sessionRepository.saveAndFlush(fixtures().preauthenticated(session));
    }

    private UUID acceptedLegacyStandardAnalysis(AnalysisAccessContext access) {
        UUID consentEventId = UUID.randomUUID();
        UUID analysisId = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO "USR_IDENTIPAT_IA"."TH_EVENTO_CONSENTIMIENTO"
                    ("UU_ID_EVENTO_CONSENTIMIENTO", "UU_ID_SESION", "NU_ID_USUARIO", "VC_VERSION_CONSENTIMIENTO",
                     "VC_HASH_DOCUMENTO", "VC_DECISION", "VC_ORIGEN", "DT_FECHA_DECISION",
                     "VC_USR_INS", "DT_FECHA_INS", "VC_HOST_INS")
                VALUES (?, ?, ?, ?, ?, 'ACCEPTED', 'STANDARD_WEB', clock_timestamp(),
                        ?, clock_timestamp(), ?)
                """, consentEventId, access.session().getSessionId(), access.user().getUserId(),
                "idempotency-test-" + consentEventId, "a".repeat(64),
                fixtures().admin().actor(), fixtures().admin().host());
        jdbc.update("""
                INSERT INTO "USR_IDENTIPAT_IA"."TT_ANALISIS"
                    ("UU_ID_ANALISIS", "NU_ID_USUARIO", "UU_ID_SESION", "UU_ID_EVENTO_CONSENTIMIENTO",
                     "VC_TIPO_ENTRADA", "VC_ESTADO", "DT_FECHA_INS", "DT_ULTIMO_CAMBIO",
                     "VC_USR_INS", "VC_HOST_INS")
                VALUES (?, ?, ?, ?, 'TEXT', 'RECEIVED', clock_timestamp(), clock_timestamp(), ?, ?)
                """, analysisId, access.user().getUserId(), access.session().getSessionId(), consentEventId,
                fixtures().admin().actor(), fixtures().admin().host());
        return analysisId;
    }
}
