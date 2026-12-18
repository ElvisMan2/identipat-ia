package com.mnk.identipatia.analysis.service;

import com.mnk.identipatia.analysis.config.AnalysisIdempotencyProperties;
import com.mnk.identipatia.analysis.dto.AnalysisCreatedResponse;
import com.mnk.identipatia.analysis.model.AnalysisInputType;
import com.mnk.identipatia.analysis.model.AnalysisStatus;
import com.mnk.identipatia.exception.ApiException;
import com.mnk.identipatia.audit.AuditContext;
import com.mnk.identipatia.audit.AuditContextException;
import com.mnk.identipatia.audit.JdbcAuditAdapter;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

@Service
public class AnalysisIdempotencyService {
    private static final String HMAC_ALGORITHM = "HmacSHA256";

    private final JdbcTemplate jdbc;
    private final AnalysisIdempotencyProperties properties;
    private final SecretKeySpec hmacKey;
    private final JdbcAuditAdapter auditAdapter;

    public AnalysisIdempotencyService(JdbcTemplate jdbc, AnalysisIdempotencyProperties properties,
            JdbcAuditAdapter auditAdapter) {
        this.jdbc = jdbc;
        this.properties = properties;
        this.auditAdapter = auditAdapter;
        this.hmacKey = new SecretKeySpec(
                properties.hmacSecret().getBytes(StandardCharsets.UTF_8), HMAC_ALGORITHM);
    }

    public String fingerprintText(String description) {
        return digest(framed(
                AnalysisInputType.TEXT.name().getBytes(StandardCharsets.UTF_8),
                (description == null ? "" : description).getBytes(StandardCharsets.UTF_8)));
    }

    public String fingerprintFile(AnalysisInputType inputType, String mediaType, byte[] bytes) {
        return digest(framed(
                inputType.name().getBytes(StandardCharsets.UTF_8),
                mediaType.getBytes(StandardCharsets.UTF_8),
                bytes));
    }

    public String fingerprintImage(String mediaType, byte[] originalBytes, String normalizedDescription) {
        String description = TextNormalizer.normalize(normalizedDescription);
        return digest(framed(
                AnalysisInputType.IMAGE.name().getBytes(StandardCharsets.UTF_8),
                mediaType.getBytes(StandardCharsets.UTF_8),
                originalBytes,
                (description == null ? "" : description).getBytes(StandardCharsets.UTF_8)));
    }

    @Transactional
    public Claim claimOrReplay(
            AnalysisAccessContext access,
            String rawKey,
            AnalysisInputType inputType,
            String payloadDigest) {
        if (rawKey == null) {
            if (properties.required()) {
                throw new ApiException(HttpStatus.BAD_REQUEST, "IDEMPOTENCY_KEY_REQUIRED",
                        "Idempotency-Key is required");
            }
            return Claim.disabled();
        }

        UUID key = validateKey(rawKey);
        AuditContext actor = access.requireAuditContext();
        String keyDigest = digest(key.toString().getBytes(StandardCharsets.UTF_8));
        lock();
        Instant now = databaseNow();
        purgeExpired(now);

        List<Row> matches = find(access, keyDigest);
        if (matches.isEmpty()) {
            UUID id = UUID.randomUUID();
            UUID token = UUID.randomUUID();
            Map<String, Object> stamp = auditAdapter.insertion(actor);
            jdbc.update("""
                    INSERT INTO "USR_IDENTIPAT_IA"."TE_IDEMPOTENCIA_ANALISIS"
                        ("UU_ID_IDEMPOTENCIA", "NU_ID_USUARIO", "VC_MODO_ACTOR", "UU_ID_SESION", "VC_HASH_CLAVE",
                         "VC_HASH_SOLICITUD", "VC_TIPO_ENTRADA", "VC_ESTADO", "UU_TOKEN_CLAIM", "DT_FECHA_INS", "DT_ULTIMO_CAMBIO",
                         "DT_EXPIRACION_CLAIM", "DT_FECHA_EXPIRACION", "VC_USR_INS", "VC_HOST_INS",
                         "VC_USR_UPD", "DT_FECHA_UPD", "VC_HOST_UPD")
                    VALUES (?, ?, ?, ?, ?, ?, ?, 'IN_PROGRESS', ?, ?, ?, ?, ?, ?, ?, NULL, NULL, NULL)
                    """, id, access.user().getUserId(), access.mode().name(), sessionId(access),
                    keyDigest, payloadDigest, inputType.name(), token, auditAt(stamp, "DT_FECHA_INS"), atUtc(now),
                    atUtc(now.plus(properties.claimTtl())), atUtc(now.plus(properties.retention())),
                    stamp.get("VC_USR_INS"), stamp.get("VC_HOST_INS"));
            return Claim.claimed(id, token, actor);
        }

        Row row = matches.getFirst();
        if (!row.payloadDigest().equals(payloadDigest) || !row.inputType().equals(inputType.name())) {
            throw new ApiException(HttpStatus.CONFLICT, "IDEMPOTENCY_KEY_CONFLICT",
                    "Idempotency-Key was already used for a different analysis request");
        }
        if ("ACCEPTED".equals(row.state())) {
            return Claim.replay(row.idempotencyId(), acceptedResponse(row.analysisId()));
        }
        if ("IN_PROGRESS".equals(row.state()) && row.claimExpiresAt().toInstant().isAfter(now)) {
            throw inProgress();
        }

        UUID token = UUID.randomUUID();
        Map<String, Object> stamp = auditAdapter.update(actor);
        int changed = jdbc.update("""
                UPDATE "USR_IDENTIPAT_IA"."TE_IDEMPOTENCIA_ANALISIS"
                SET "VC_ESTADO" = 'IN_PROGRESS', "UU_TOKEN_CLAIM" = ?, "DT_EXPIRACION_CLAIM" = ?,
                    "DT_ULTIMO_CAMBIO" = ?, "DT_FECHA_EXPIRACION" = ?,
                    "VC_USR_UPD" = ?, "DT_FECHA_UPD" = ?, "VC_HOST_UPD" = ?
                WHERE "UU_ID_IDEMPOTENCIA" = ? AND "VC_ESTADO" IN ('IN_PROGRESS', 'RELEASED')
                """, token, atUtc(now.plus(properties.claimTtl())), atUtc(now),
                atUtc(now.plus(properties.retention())), stamp.get("VC_USR_UPD"),
                auditAt(stamp, "DT_FECHA_UPD"), stamp.get("VC_HOST_UPD"), row.idempotencyId());
        if (changed != 1) {
            throw inProgress();
        }
        return Claim.claimed(row.idempotencyId(), token, actor);
    }

    void accept(Claim claim, UUID analysisId) {
        if (!claim.enabled()) {
            return;
        }
        if (!claim.claimed()) {
            throw new IllegalArgumentException("A replay cannot be accepted again");
        }
        Instant now = databaseNow();
        Map<String, Object> stamp = auditAdapter.update(claim.requireAuditContext());
        int changed = jdbc.update("""
                UPDATE "USR_IDENTIPAT_IA"."TE_IDEMPOTENCIA_ANALISIS"
                SET "VC_ESTADO" = 'ACCEPTED', "UU_TOKEN_CLAIM" = NULL, "DT_EXPIRACION_CLAIM" = NULL,
                    "UU_ID_ANALISIS" = ?, "DT_FECHA_ADMISION" = ?, "DT_ULTIMO_CAMBIO" = ?, "DT_FECHA_EXPIRACION" = ?,
                    "VC_USR_UPD" = ?, "DT_FECHA_UPD" = ?, "VC_HOST_UPD" = ?
                WHERE "UU_ID_IDEMPOTENCIA" = ? AND "VC_ESTADO" = 'IN_PROGRESS'
                  AND "UU_TOKEN_CLAIM" = ? AND "DT_EXPIRACION_CLAIM" > ?
                """, analysisId, atUtc(now), atUtc(now), atUtc(now.plus(properties.retention())),
                stamp.get("VC_USR_UPD"), auditAt(stamp, "DT_FECHA_UPD"), stamp.get("VC_HOST_UPD"),
                claim.idempotencyId(), claim.claimToken(), atUtc(now));
        if (changed != 1) {
            throw inProgress();
        }
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void release(Claim claim) {
        if (!claim.enabled() || !claim.claimed()) {
            return;
        }
        lock();
        Instant now = databaseNow();
        Map<String, Object> stamp = auditAdapter.update(claim.requireAuditContext());
        jdbc.update("""
                UPDATE "USR_IDENTIPAT_IA"."TE_IDEMPOTENCIA_ANALISIS"
                SET "VC_ESTADO" = 'RELEASED', "UU_TOKEN_CLAIM" = NULL, "DT_EXPIRACION_CLAIM" = NULL,
                    "DT_ULTIMO_CAMBIO" = ?, "DT_FECHA_EXPIRACION" = ?,
                    "VC_USR_UPD" = ?, "DT_FECHA_UPD" = ?, "VC_HOST_UPD" = ?
                WHERE "UU_ID_IDEMPOTENCIA" = ? AND "VC_ESTADO" = 'IN_PROGRESS' AND "UU_TOKEN_CLAIM" = ?
                """, atUtc(now), atUtc(now.plus(properties.retention())),
                stamp.get("VC_USR_UPD"), auditAt(stamp, "DT_FECHA_UPD"), stamp.get("VC_HOST_UPD"),
                claim.idempotencyId(), claim.claimToken());
    }

    private List<Row> find(AnalysisAccessContext access, String keyDigest) {
        String sql;
        Object[] arguments;
        if (access.mode() == AnalysisAccessContext.Mode.STANDARD_SESSION) {
            sql = """
                    SELECT "UU_ID_IDEMPOTENCIA", "VC_HASH_SOLICITUD", "VC_TIPO_ENTRADA", "VC_ESTADO",
                           "DT_EXPIRACION_CLAIM", "UU_ID_ANALISIS"
                    FROM "USR_IDENTIPAT_IA"."TE_IDEMPOTENCIA_ANALISIS"
                    WHERE "VC_MODO_ACTOR" = 'STANDARD_SESSION' AND "NU_ID_USUARIO" = ?
                      AND "UU_ID_SESION" = ? AND "VC_HASH_CLAVE" = ?
                    """;
            arguments = new Object[] {access.user().getUserId(), sessionId(access), keyDigest};
        } else {
            sql = """
                    SELECT "UU_ID_IDEMPOTENCIA", "VC_HASH_SOLICITUD", "VC_TIPO_ENTRADA", "VC_ESTADO",
                           "DT_EXPIRACION_CLAIM", "UU_ID_ANALISIS"
                    FROM "USR_IDENTIPAT_IA"."TE_IDEMPOTENCIA_ANALISIS"
                    WHERE "VC_MODO_ACTOR" = 'ADMIN_JWT' AND "NU_ID_USUARIO" = ? AND "VC_HASH_CLAVE" = ?
                    """;
            arguments = new Object[] {access.user().getUserId(), keyDigest};
        }
        return jdbc.query(sql, (result, rowNumber) -> new Row(
                result.getObject("UU_ID_IDEMPOTENCIA", UUID.class),
                result.getString("VC_HASH_SOLICITUD"),
                result.getString("VC_TIPO_ENTRADA"),
                result.getString("VC_ESTADO"),
                result.getObject("DT_EXPIRACION_CLAIM", OffsetDateTime.class),
                result.getObject("UU_ID_ANALISIS", UUID.class)), arguments);
    }

    private AnalysisCreatedResponse acceptedResponse(UUID analysisId) {
        return jdbc.queryForObject("""
                SELECT "DT_FECHA_INS" FROM "USR_IDENTIPAT_IA"."TT_ANALISIS" WHERE "UU_ID_ANALISIS" = ?
                """, (result, rowNumber) -> new AnalysisCreatedResponse(
                analysisId, AnalysisStatus.RECEIVED,
                result.getObject("DT_FECHA_INS", OffsetDateTime.class).toInstant()), analysisId);
    }

    private UUID validateKey(String rawKey) {
        if (rawKey.isBlank() || rawKey.length() > properties.maxKeyLength()) {
            throw invalidKey();
        }
        try {
            UUID parsed = UUID.fromString(rawKey);
            if (parsed.version() != 4 || !parsed.toString().equals(rawKey.toLowerCase(Locale.ROOT))) {
                throw invalidKey();
            }
            return parsed;
        } catch (IllegalArgumentException exception) {
            throw invalidKey();
        }
    }

    private void purgeExpired(Instant now) {
        jdbc.update("""
                DELETE FROM "USR_IDENTIPAT_IA"."TE_IDEMPOTENCIA_ANALISIS"
                WHERE "DT_FECHA_EXPIRACION" <= ?
                  AND ("VC_ESTADO" <> 'IN_PROGRESS' OR "DT_EXPIRACION_CLAIM" <= ?)
                """, atUtc(now), atUtc(now));
    }

    private void lock() {
        jdbc.queryForObject("SELECT pg_advisory_xact_lock(?)", Object.class,
                AnalysisAdmissionService.ADVISORY_LOCK_KEY);
    }

    private Instant databaseNow() {
        OffsetDateTime value = jdbc.queryForObject("SELECT clock_timestamp()", OffsetDateTime.class);
        if (value == null) {
            throw new IllegalStateException("PostgreSQL did not return the idempotency timestamp");
        }
        return value.toInstant();
    }

    private String digest(byte[] value) {
        try {
            Mac mac = Mac.getInstance(HMAC_ALGORITHM);
            mac.init(hmacKey);
            return HexFormat.of().formatHex(mac.doFinal(value));
        } catch (GeneralSecurityException exception) {
            throw new IllegalStateException("HMAC-SHA256 is unavailable", exception);
        }
    }

    private static byte[] framed(byte[]... values) {
        int size = 0;
        for (byte[] value : values) {
            size += Integer.BYTES + value.length;
        }
        ByteBuffer buffer = ByteBuffer.allocate(size);
        for (byte[] value : values) {
            buffer.putInt(value.length).put(value);
        }
        return buffer.array();
    }

    private static UUID sessionId(AnalysisAccessContext access) {
        return access.session() == null ? null : access.session().getSessionId();
    }

    private ApiException inProgress() {
        return new ApiException(HttpStatus.CONFLICT, "IDEMPOTENCY_REQUEST_IN_PROGRESS",
                "The analysis request is still being received", retryAfterSeconds(properties.inProgressRetryAfter()));
    }

    private static ApiException invalidKey() {
        return new ApiException(HttpStatus.BAD_REQUEST, "INVALID_IDEMPOTENCY_KEY",
                "Idempotency-Key must be a canonical UUID v4");
    }

    private static long retryAfterSeconds(Duration duration) {
        return Math.max(1, (duration.toMillis() + 999) / 1000);
    }

    private static OffsetDateTime atUtc(Instant instant) {
        return OffsetDateTime.ofInstant(instant, ZoneOffset.UTC);
    }

    private static OffsetDateTime auditAt(Map<String, Object> stamp, String key) {
        return atUtc((Instant) stamp.get(key));
    }

    private record Row(
            UUID idempotencyId,
            String payloadDigest,
            String inputType,
            String state,
            OffsetDateTime claimExpiresAt,
            UUID analysisId) {
    }

    public record Claim(
            UUID idempotencyId,
            UUID claimToken,
            AnalysisCreatedResponse replay,
            boolean enabled,
            boolean claimed,
            AuditContext auditContext) {

        public Claim(UUID idempotencyId, UUID claimToken, AnalysisCreatedResponse replay,
                boolean enabled, boolean claimed) {
            this(idempotencyId, claimToken, replay, enabled, claimed, null);
        }

        AuditContext requireAuditContext() {
            if (auditContext == null) {
                throw new AuditContextException("Idempotency audit context is required");
            }
            return auditContext;
        }

        static Claim disabled() {
            return new Claim(null, null, null, false, false, null);
        }

        static Claim claimed(UUID idempotencyId, UUID claimToken) {
            return new Claim(idempotencyId, claimToken, null, true, true, null);
        }

        static Claim claimed(UUID idempotencyId, UUID claimToken, AuditContext auditContext) {
            return new Claim(idempotencyId, claimToken, null, true, true, auditContext);
        }

        static Claim replay(UUID idempotencyId, AnalysisCreatedResponse response) {
            return new Claim(idempotencyId, null, response, true, false, null);
        }

        public boolean replayed() {
            return replay != null;
        }
    }
}
