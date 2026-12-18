package com.mnk.identipatia.analysis.worker;

import com.mnk.identipatia.analysis.config.AnalysisProperties;
import com.mnk.identipatia.audit.*;
import jakarta.persistence.EntityManager;
import jakarta.persistence.Query;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class AnalysisClaimAuditTest {
    private final EntityManager entityManager = mock(EntityManager.class);
    private final Query query = mock(Query.class);
    private final Clock clock = Clock.fixed(Instant.parse("2026-12-18T10:00:00Z"), ZoneOffset.UTC);
    private final AnalysisClaimService service = new AnalysisClaimService(entityManager, properties(), clock,
            new JdbcAuditAdapter(new AuditValuesFactory(clock)),
            new TechnicalIdentityProvider(() -> "worker-host"));

    @Test
    void claimUsesPhysicalCteLeaseAndTechnicalUpdateInOneStatement() {
        UUID id = UUID.randomUUID();
        when(entityManager.createNativeQuery(anyString())).thenReturn(query);
        when(query.getResultList()).thenReturn(List.of(id));

        assertThat(service.claimNext("worker-1")).contains(id);
        String sql = mockingDetails(entityManager).getInvocations().stream()
                .filter(invocation -> invocation.getMethod().getName().equals("createNativeQuery"))
                .map(invocation -> (String) invocation.getArgument(0)).findFirst().orElseThrow();
        assertThat(sql).contains("WITH candidate", "FOR UPDATE SKIP LOCKED", "UPDATE \"USR_IDENTIPAT_IA\".\"TT_ANALISIS\"",
                "RETURNING analysis.\"UU_ID_ANALISIS\"", "\"VC_USR_UPD\" = :auditActor",
                "\"DT_FECHA_UPD\" = :auditAt", "\"VC_HOST_UPD\" = :auditHost",
                "\"DT_ULTIMO_CAMBIO\" = :now", "\"DT_FIN_LEASE\" = :leaseUntil");
        verify(query).setParameter("auditActor", "PRC:ANALYSIS_WORKER");
        verify(query).setParameter("auditHost", "worker-host");
        verify(query).setParameter("auditAt", clock.instant());
        verify(query).setParameter("workerId", "worker-1");
    }

    @Test
    void lostClaimAndReleaseDoNotReportAWrite() {
        when(entityManager.createNativeQuery(anyString())).thenReturn(query);
        when(query.getResultList()).thenReturn(List.of());
        when(query.setParameter(anyString(), any())).thenReturn(query);
        when(query.executeUpdate()).thenReturn(0);

        assertThat(service.claimNext("worker-1")).isEmpty();
        assertThat(service.release(UUID.randomUUID(), "worker-1")).isFalse();
        String release = mockingDetails(entityManager).getInvocations().stream()
                .filter(invocation -> invocation.getMethod().getName().equals("createNativeQuery"))
                .map(invocation -> (String) invocation.getArgument(0)).skip(1).findFirst().orElseThrow();
        assertThat(release).contains("\"VC_PROPIETARIO_LEASE\" = :workerId",
                "\"VC_USR_UPD\" = :auditActor", "\"DT_FECHA_UPD\" = :auditAt");
    }

    private static AnalysisProperties properties() {
        return new AnalysisProperties(20, 20_000, true, Duration.ofSeconds(2), 1, 0,
                Duration.ofSeconds(120), 2, Duration.ofSeconds(5), 4000,
                new AnalysisProperties.Pdf(10_485_760, 50, Duration.ofDays(7), Duration.ofHours(1)),
                new AnalysisProperties.Audio(20_971_520, 180),
                new AnalysisProperties.Image(false, 5_242_880, 20_000_000,
                        Duration.ofDays(7), Duration.ofHours(1)));
    }
}
