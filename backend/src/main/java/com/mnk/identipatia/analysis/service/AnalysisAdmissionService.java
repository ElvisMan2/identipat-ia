package com.mnk.identipatia.analysis.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.mnk.identipatia.analysis.config.AnalysisAdmissionProperties;
import com.mnk.identipatia.analysis.dto.AnalysisCreatedResponse;
import com.mnk.identipatia.analysis.model.AnalysisInputType;
import com.mnk.identipatia.exception.ApiException;
import com.mnk.identipatia.legal.model.UserTermsAcceptance;
import com.mnk.identipatia.audit.AuditContext;
import com.mnk.identipatia.audit.JdbcAuditAdapter;
import com.mnk.identipatia.audit.TechnicalActor;
import com.mnk.identipatia.audit.TechnicalIdentityProvider;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;

@Service
public class AnalysisAdmissionService {
    // Stable, application-specific key. The transaction-scoped PostgreSQL lock
    // serializes admission decisions across every backend JVM.
    static final long ADVISORY_LOCK_KEY = 4_942_446_500_001L;

    private final JdbcTemplate jdbc;
    private final AnalysisAdmissionProperties properties;
    private final AnalysisCreationPersistenceService creationService;
    private final AnalysisIdempotencyService idempotencyService;
    private final JdbcAuditAdapter auditAdapter;
    private final TechnicalIdentityProvider technicalIdentity;

    public AnalysisAdmissionService(
            JdbcTemplate jdbc,
            AnalysisAdmissionProperties properties,
            AnalysisCreationPersistenceService creationService,
            AnalysisIdempotencyService idempotencyService,
            JdbcAuditAdapter auditAdapter, TechnicalIdentityProvider technicalIdentity) {
        this.jdbc = jdbc;
        this.properties = properties;
        this.creationService = creationService;
        this.idempotencyService = idempotencyService;
        this.auditAdapter = auditAdapter;
        this.technicalIdentity = technicalIdentity;
    }

    @Transactional
    public Reservation reserve(AnalysisAccessContext access, AnalysisInputType inputType) {
        if (!properties.enabled()) {
            return Reservation.disabled();
        }
        AuditContext actor = access.requireAuditContext();
        lock();
        Instant now = databaseNow();
        expire(now);

        long userId = access.user().getUserId();
        boolean standard = access.mode() == AnalysisAccessContext.Mode.STANDARD_SESSION;
        if (standard) {
            enforceQuota(userId, inputType, now);
            long active = count("""
                    SELECT COUNT(*)
                    FROM "USR_IDENTIPAT_IA"."TT_ADMISION_ANALISIS" admission
                    LEFT JOIN "USR_IDENTIPAT_IA"."TT_ANALISIS" analysis ON analysis."UU_ID_ANALISIS" = admission."UU_ID_ANALISIS"
                    WHERE admission."NU_ID_USUARIO" = ?
                      AND admission."VC_MODO_ACTOR" = 'STANDARD_SESSION'
                      AND ((admission."VC_ESTADO" = 'RESERVED' AND admission."DT_FECHA_EXPIRACION" > ?)
                        OR (admission."VC_ESTADO" = 'ACCEPTED'
                            AND analysis."VC_ESTADO" IN ('RECEIVED', 'PREPROCESSING', 'ANALYZING')))
                    """, userId, atUtc(now));
            if (active >= properties.standardMaxActive()) {
                reject(HttpStatus.TOO_MANY_REQUESTS, "ANALYSIS_ALREADY_ACTIVE",
                        "An analysis is already active for this user", properties.retryAfter());
            }
        }

        long globalActive = count("""
                SELECT COUNT(*)
                FROM "USR_IDENTIPAT_IA"."TT_ADMISION_ANALISIS" admission
                LEFT JOIN "USR_IDENTIPAT_IA"."TT_ANALISIS" analysis ON analysis."UU_ID_ANALISIS" = admission."UU_ID_ANALISIS"
                WHERE (admission."VC_ESTADO" = 'RESERVED' AND admission."DT_FECHA_EXPIRACION" > ?)
                   OR (admission."VC_ESTADO" = 'ACCEPTED'
                       AND analysis."VC_ESTADO" IN ('RECEIVED', 'PREPROCESSING', 'ANALYZING'))
                """, atUtc(now));
        if (globalActive >= properties.globalMaxActive()) {
            reject(HttpStatus.SERVICE_UNAVAILABLE, "ANALYSIS_CAPACITY_EXCEEDED",
                    "Analysis capacity is temporarily unavailable", properties.retryAfter());
        }

        if (inputType == AnalysisInputType.AUDIO) {
            long audioReservations = count("""
                    SELECT COUNT(*) FROM "USR_IDENTIPAT_IA"."TT_ADMISION_ANALISIS"
                    WHERE "VC_TIPO_ENTRADA" = 'AUDIO' AND "VC_ESTADO" = 'RESERVED' AND "DT_FECHA_EXPIRACION" > ?
                    """, atUtc(now));
            if (audioReservations >= properties.audioMaxPreprocessing()) {
                reject(HttpStatus.SERVICE_UNAVAILABLE, "AUDIO_PREPROCESSING_BUSY",
                        "Audio preprocessing is temporarily busy", properties.retryAfter());
            }
        }

        UUID admissionId = UUID.randomUUID();
        Map<String, Object> stamp = auditAdapter.insertion(actor);
        jdbc.update("""
                INSERT INTO "USR_IDENTIPAT_IA"."TT_ADMISION_ANALISIS"
                    ("UU_ID_ADMISION", "NU_ID_USUARIO", "VC_TIPO_ENTRADA", "VC_MODO_ACTOR", "VC_ESTADO",
                     "DT_FECHA_RESERVA", "DT_FECHA_EXPIRACION", "VC_USR_INS", "DT_FECHA_INS",
                     "VC_HOST_INS", "VC_USR_UPD", "DT_FECHA_UPD", "VC_HOST_UPD")
                VALUES (?, ?, ?, ?, 'RESERVED', ?, ?, ?, ?, ?, NULL, NULL, NULL)
                """, admissionId, userId, inputType.name(), access.mode().name(), atUtc(now),
                atUtc(now.plus(properties.reservationTtl())), stamp.get("VC_USR_INS"),
                auditAt(stamp, "DT_FECHA_INS"), stamp.get("VC_HOST_INS"));
        return new Reservation(admissionId, true, actor);
    }

    @Transactional
    public AnalysisCreatedResponse confirm(
            Reservation reservation,
            AnalysisAccessContext access,
            AnalysisInputType inputType,
            String originalText,
            String processedText,
            JsonNode sourceMetadata,
            UserTermsAcceptance acceptance) {
        return confirm(reservation, AnalysisIdempotencyService.Claim.disabled(), access,
                inputType, originalText, processedText, sourceMetadata, acceptance);
    }

    @Transactional
    public AnalysisCreatedResponse confirm(
            Reservation reservation,
            AnalysisIdempotencyService.Claim idempotencyClaim,
            AnalysisAccessContext access,
            AnalysisInputType inputType,
            String originalText,
            String processedText,
            JsonNode sourceMetadata,
            UserTermsAcceptance acceptance) {
        return confirm(reservation, idempotencyClaim, access, inputType, originalText,
                processedText, sourceMetadata, acceptance, null);
    }

    @Transactional
    public AnalysisCreatedResponse confirm(
            Reservation reservation,
            AnalysisIdempotencyService.Claim idempotencyClaim,
            AnalysisAccessContext access,
            AnalysisInputType inputType,
            String originalText,
            String processedText,
            JsonNode sourceMetadata,
            UserTermsAcceptance acceptance,
            AnalysisCreationPersistenceService.PdfDocumentPayload pdfDocument) {
        return confirm(reservation, idempotencyClaim, access, inputType, originalText,
                processedText, sourceMetadata, acceptance, pdfDocument, null);
    }

    @Transactional
    public AnalysisCreatedResponse confirm(
            Reservation reservation,
            AnalysisIdempotencyService.Claim idempotencyClaim,
            AnalysisAccessContext access,
            AnalysisInputType inputType,
            String originalText,
            String processedText,
            JsonNode sourceMetadata,
            UserTermsAcceptance acceptance,
            AnalysisCreationPersistenceService.PdfDocumentPayload pdfDocument,
            AnalysisCreationPersistenceService.ImageDocumentPayload imageDocument) {
        if (!reservation.enabled()) {
            AnalysisCreatedResponse created = creationService.create(
                    access, inputType, originalText, processedText, sourceMetadata, acceptance,
                    pdfDocument, imageDocument);
            idempotencyService.accept(idempotencyClaim, created.analysisId());
            return created;
        }
        lock();
        Instant now = databaseNow();
        expire(now);
        Integer available = jdbc.queryForObject("""
                SELECT COUNT(*) FROM "USR_IDENTIPAT_IA"."TT_ADMISION_ANALISIS"
                WHERE "UU_ID_ADMISION" = ? AND "VC_ESTADO" = 'RESERVED' AND "DT_FECHA_EXPIRACION" > ?
                """, Integer.class, reservation.admissionId(), atUtc(now));
        if (available == null || available != 1) {
            reject(HttpStatus.SERVICE_UNAVAILABLE, "ANALYSIS_CAPACITY_EXCEEDED",
                    "The analysis reservation expired before it could be accepted", properties.retryAfter());
        }

        AnalysisCreatedResponse created = creationService.create(
                access, inputType, originalText, processedText, sourceMetadata, acceptance,
                pdfDocument, imageDocument);
        Map<String, Object> stamp = auditAdapter.update(access.requireAuditContext());
        int changed = jdbc.update("""
                UPDATE "USR_IDENTIPAT_IA"."TT_ADMISION_ANALISIS"
                SET "VC_ESTADO" = 'ACCEPTED', "UU_ID_ANALISIS" = ?, "DT_FECHA_ADMISION" = ?,
                    "VC_USR_UPD" = ?, "DT_FECHA_UPD" = ?, "VC_HOST_UPD" = ?
                WHERE "UU_ID_ADMISION" = ? AND "VC_ESTADO" = 'RESERVED' AND "DT_FECHA_EXPIRACION" > ?
                """, created.analysisId(), atUtc(now), stamp.get("VC_USR_UPD"),
                auditAt(stamp, "DT_FECHA_UPD"), stamp.get("VC_HOST_UPD"),
                reservation.admissionId(), atUtc(now));
        if (changed != 1) {
            throw new IllegalStateException("Analysis reservation changed during confirmation");
        }
        idempotencyService.accept(idempotencyClaim, created.analysisId());
        return created;
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void release(Reservation reservation) {
        if (!reservation.enabled()) {
            return;
        }
        lock();
        Instant now = databaseNow();
        Map<String, Object> stamp = auditAdapter.update(reservation.requireAuditContext());
        jdbc.update("""
                UPDATE "USR_IDENTIPAT_IA"."TT_ADMISION_ANALISIS"
                SET "VC_ESTADO" = 'RELEASED', "DT_FECHA_LIBERACION" = ?,
                    "VC_USR_UPD" = ?, "DT_FECHA_UPD" = ?, "VC_HOST_UPD" = ?
                WHERE "UU_ID_ADMISION" = ? AND "VC_ESTADO" = 'RESERVED'
                """, atUtc(now), stamp.get("VC_USR_UPD"), auditAt(stamp, "DT_FECHA_UPD"),
                stamp.get("VC_HOST_UPD"), reservation.admissionId());
    }

    private void enforceQuota(long userId, AnalysisInputType inputType, Instant now) {
        List<Duration> exhaustedWindows = new ArrayList<>(3);
        addIfExhausted(exhaustedWindows,
                retryAfterForWindow(userId, null, now, Duration.ofHours(1), properties.standardMaxPerHour()));
        addIfExhausted(exhaustedWindows,
                retryAfterForWindow(userId, null, now, Duration.ofHours(24), properties.standardMaxPer24Hours()));
        if (inputType == AnalysisInputType.AUDIO) {
            addIfExhausted(exhaustedWindows,
                    retryAfterForWindow(userId, AnalysisInputType.AUDIO, now, Duration.ofHours(24),
                            properties.standardAudioMaxPer24Hours()));
        }
        if (!exhaustedWindows.isEmpty()) {
            Duration retry = exhaustedWindows.stream().max(Duration::compareTo).orElse(properties.retryAfter());
            reject(HttpStatus.TOO_MANY_REQUESTS, "ANALYSIS_QUOTA_EXCEEDED",
                    "The analysis quota has been exceeded", retry);
        }
    }

    private Duration retryAfterForWindow(
            long userId, AnalysisInputType inputType, Instant now, Duration window, int limit) {
        Instant threshold = now.minus(window);
        String typeClause = inputType == null ? "" : " AND \"VC_TIPO_ENTRADA\" = 'AUDIO'";
        String base = """
                FROM "USR_IDENTIPAT_IA"."TT_ADMISION_ANALISIS"
                WHERE "NU_ID_USUARIO" = ? AND "VC_MODO_ACTOR" = 'STANDARD_SESSION'
                  AND "VC_ESTADO" IN ('RESERVED', 'ACCEPTED')
                  AND "DT_FECHA_RESERVA" > ?
                  AND ("VC_ESTADO" <> 'RESERVED' OR "DT_FECHA_EXPIRACION" > ?)
                """ + typeClause;
        List<OffsetDateTime> used = jdbc.queryForList(
                "SELECT \"DT_FECHA_RESERVA\" " + base + " ORDER BY \"DT_FECHA_RESERVA\"",
                OffsetDateTime.class, userId, atUtc(threshold), atUtc(now));
        if (used.size() < limit) {
            return null;
        }
        Instant admissionOpportunity = used.get(used.size() - limit).toInstant().plus(window);
        return Duration.between(now, admissionOpportunity);
    }

    private static void addIfExhausted(List<Duration> exhaustedWindows, Duration retryAfter) {
        if (retryAfter != null) {
            exhaustedWindows.add(retryAfter);
        }
    }

    private void lock() {
        jdbc.queryForObject("SELECT pg_advisory_xact_lock(?)", Object.class, ADVISORY_LOCK_KEY);
    }

    private Instant databaseNow() {
        OffsetDateTime value = jdbc.queryForObject("SELECT clock_timestamp()", OffsetDateTime.class);
        if (value == null) {
            throw new IllegalStateException("PostgreSQL did not return the admission timestamp");
        }
        return value.toInstant();
    }

    private void expire(Instant now) {
        Map<String, Object> stamp = auditAdapter.update(
                AuditContext.process(TechnicalActor.ADMISSION_MAINTENANCE, technicalIdentity));
        jdbc.update("""
                UPDATE "USR_IDENTIPAT_IA"."TT_ADMISION_ANALISIS"
                SET "VC_ESTADO" = 'RELEASED', "DT_FECHA_LIBERACION" = ?,
                    "VC_USR_UPD" = ?, "DT_FECHA_UPD" = ?, "VC_HOST_UPD" = ?
                WHERE "VC_ESTADO" = 'RESERVED' AND "DT_FECHA_EXPIRACION" <= ?
                """, atUtc(now), stamp.get("VC_USR_UPD"), auditAt(stamp, "DT_FECHA_UPD"),
                stamp.get("VC_HOST_UPD"), atUtc(now));
    }

    private long count(String sql, Object... arguments) {
        Long value = jdbc.queryForObject(sql, Long.class, arguments);
        return value == null ? 0 : value;
    }

    private static OffsetDateTime atUtc(Instant instant) {
        return OffsetDateTime.ofInstant(instant, ZoneOffset.UTC);
    }

    private static OffsetDateTime auditAt(Map<String, Object> stamp, String key) {
        return atUtc((Instant) stamp.get(key));
    }

    private static void reject(HttpStatus status, String code, String message, Duration retryAfter) {
        long seconds = Math.max(1, (retryAfter.toMillis() + 999) / 1000);
        throw new ApiException(status, code, message, seconds);
    }

    public record Reservation(UUID admissionId, boolean enabled, AuditContext auditContext) {
        public Reservation(UUID admissionId, boolean enabled) {
            this(admissionId, enabled, null);
        }

        AuditContext requireAuditContext() {
            if (auditContext == null) {
                throw new com.mnk.identipatia.audit.AuditContextException("Admission audit context is required");
            }
            return auditContext;
        }

        static Reservation disabled() {
            return new Reservation(null, false, null);
        }
    }
}
