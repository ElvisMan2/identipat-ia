package com.mnk.identipatia.reporting.service;

import org.junit.jupiter.api.Test;
import com.mnk.identipatia.audit.*;
import com.mnk.identipatia.reporting.model.*;
import com.mnk.identipatia.reporting.repository.*;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.*;

class AnalysisReportContextServiceTest {
    @Test
    void snapshotIsInsertedWithWorkerIdentityAtExistingBindingPoint() throws Exception {
        var disclaimers = mock(ReportDisclaimerRepository.class);
        var contexts = mock(AnalysisReportContextRepository.class);
        var active = new ReportDisclaimer();
        active.setDisclaimerId(UUID.randomUUID());
        active.setStatus(ReportDisclaimerStatus.ACTIVE);
        when(disclaimers.lockAllInStableOrder()).thenReturn(List.of(active));
        when(contexts.save(org.mockito.ArgumentMatchers.any(AnalysisReportContext.class)))
                .thenAnswer(invocation -> invocation.getArgument(0));
        Instant now = Instant.parse("2026-12-18T10:00:00Z");
        var service = new AnalysisReportContextService(disclaimers, contexts,
                new JpaAuditAdapter(new AuditValuesFactory(Clock.fixed(now, ZoneOffset.UTC))));
        UUID id = UUID.randomUUID();
        var context = service.bindToActiveDisclaimer(id, now, "analysis-result/3.0",
                AuditContext.process(TechnicalActor.ANALYSIS_WORKER,
                        new TechnicalIdentityProvider(() -> "worker-host")));
        assertThat(context.getAnalysisId()).isEqualTo(id);
        assertThat(context.getDisclaimerId()).isEqualTo(active.getDisclaimerId());
        assertThat(context.getReportVersion()).isEqualTo("diagnostic-report/1.1");
        assertThat(context.getCreatedAt()).isEqualTo(now);
        var actor = JpaAuditFields.class.getDeclaredField("insertionActor");
        actor.setAccessible(true);
        assertThat(actor.get(context)).isEqualTo("PRC:ANALYSIS_WORKER");
    }

    @Test
    void mapsCanonicalResultVersionsToTheirPresentationVersions() {
        assertThat(AnalysisReportContextService.reportVersionForResult("analysis-result/1.0"))
                .isEqualTo("diagnostic-report/1.0");
        assertThat(AnalysisReportContextService.reportVersionForResult("analysis-result/2.0"))
                .isEqualTo("diagnostic-report/1.0");
        assertThat(AnalysisReportContextService.reportVersionForResult("analysis-result/3.0"))
                .isEqualTo("diagnostic-report/1.1");
    }

    @Test
    void rejectsUnknownOrMissingCanonicalResultVersionInsteadOfFallingBack() {
        assertThatThrownBy(() -> AnalysisReportContextService.reportVersionForResult("analysis-result/9.0"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("analysis-result/9.0");
        assertThatThrownBy(() -> AnalysisReportContextService.reportVersionForResult(null))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("Unsupported analysis result schema version");
    }
}
