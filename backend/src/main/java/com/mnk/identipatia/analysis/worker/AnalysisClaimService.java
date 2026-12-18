package com.mnk.identipatia.analysis.worker;

import com.mnk.identipatia.analysis.config.AnalysisProperties;
import com.mnk.identipatia.audit.AuditContext;
import com.mnk.identipatia.audit.JdbcAuditAdapter;
import com.mnk.identipatia.audit.TechnicalActor;
import com.mnk.identipatia.audit.TechnicalIdentityProvider;
import jakarta.persistence.EntityManager;
import jakarta.persistence.Query;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

@Service
public class AnalysisClaimService {
    private final EntityManager entityManager;
    private final AnalysisProperties properties;
    private final Clock clock;
    private final JdbcAuditAdapter auditAdapter;
    private final TechnicalIdentityProvider technicalIdentity;

    public AnalysisClaimService(EntityManager entityManager, AnalysisProperties properties, Clock clock,
            JdbcAuditAdapter auditAdapter, TechnicalIdentityProvider technicalIdentity) {
        this.entityManager = entityManager;
        this.properties = properties;
        this.clock = clock;
        this.auditAdapter = auditAdapter;
        this.technicalIdentity = technicalIdentity;
    }

    @Transactional
    public Optional<UUID> claimNext(String workerId) {
        Instant now = clock.instant();
        var audit = auditAdapter.update(AuditContext.process(TechnicalActor.ANALYSIS_WORKER, technicalIdentity));
        Query query = entityManager.createNativeQuery("""
                WITH candidate AS (
                    SELECT "UU_ID_ANALISIS"
                    FROM "USR_IDENTIPAT_IA"."TT_ANALISIS"
                    WHERE "VC_ESTADO" IN ('RECEIVED', 'ANALYZING')
                      AND ("DT_PROXIMO_INTENTO" IS NULL OR "DT_PROXIMO_INTENTO" <= :now)
                      AND ("DT_FIN_LEASE" IS NULL OR "DT_FIN_LEASE" < :now)
                    ORDER BY "DT_FECHA_INS", "UU_ID_ANALISIS"
                    FOR UPDATE SKIP LOCKED
                    LIMIT 1
                )
                UPDATE "USR_IDENTIPAT_IA"."TT_ANALISIS" AS analysis
                SET "VC_ESTADO" = 'ANALYZING',
                    "DT_FECHA_INICIO" = COALESCE(analysis."DT_FECHA_INICIO", :now),
                    "DT_ULTIMO_CAMBIO" = :now,
                    "VC_PROPIETARIO_LEASE" = :workerId,
                    "DT_FIN_LEASE" = :leaseUntil,
                    "VC_USR_UPD" = :auditActor,
                    "DT_FECHA_UPD" = :auditAt,
                    "VC_HOST_UPD" = :auditHost
                FROM candidate
                WHERE analysis."UU_ID_ANALISIS" = candidate."UU_ID_ANALISIS"
                RETURNING analysis."UU_ID_ANALISIS"
                """);
        query.setParameter("now", now);
        query.setParameter("workerId", workerId);
        query.setParameter("leaseUntil", now.plus(properties.leaseDuration()));
        query.setParameter("auditActor", audit.get("VC_USR_UPD"));
        query.setParameter("auditAt", audit.get("DT_FECHA_UPD"));
        query.setParameter("auditHost", audit.get("VC_HOST_UPD"));
        @SuppressWarnings("unchecked")
        List<Object> rows = query.getResultList();
        return rows.isEmpty() ? Optional.empty() : Optional.of((UUID) rows.getFirst());
    }

    @Transactional
    public boolean release(UUID analysisId, String workerId) {
        var audit = auditAdapter.update(AuditContext.process(TechnicalActor.ANALYSIS_WORKER, technicalIdentity));
        int changed = entityManager.createNativeQuery("""
                UPDATE "USR_IDENTIPAT_IA"."TT_ANALISIS"
                SET "VC_PROPIETARIO_LEASE" = NULL, "DT_FIN_LEASE" = NULL, "DT_ULTIMO_CAMBIO" = :now,
                    "VC_USR_UPD" = :auditActor, "DT_FECHA_UPD" = :auditAt,
                    "VC_HOST_UPD" = :auditHost
                WHERE "UU_ID_ANALISIS" = :analysisId
                  AND "VC_PROPIETARIO_LEASE" = :workerId
                  AND "VC_ESTADO" IN ('RECEIVED', 'ANALYZING')
                """)
                .setParameter("now", clock.instant())
                .setParameter("analysisId", analysisId)
                .setParameter("workerId", workerId)
                .setParameter("auditActor", audit.get("VC_USR_UPD"))
                .setParameter("auditAt", audit.get("DT_FECHA_UPD"))
                .setParameter("auditHost", audit.get("VC_HOST_UPD"))
                .executeUpdate();
        return changed == 1;
    }
}
