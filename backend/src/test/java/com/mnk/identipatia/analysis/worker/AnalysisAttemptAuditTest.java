package com.mnk.identipatia.analysis.worker;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.mnk.identipatia.ai.GenerativeAiProvider;
import com.mnk.identipatia.ai.model.*;
import com.mnk.identipatia.ai.prompt.PromptRenderer;
import com.mnk.identipatia.ai.prompt.PromptRegistry;
import com.mnk.identipatia.ai.schema.OutputSchemaRegistry;
import com.mnk.identipatia.analysis.config.AnalysisProperties;
import com.mnk.identipatia.analysis.model.*;
import com.mnk.identipatia.analysis.repository.*;
import com.mnk.identipatia.analysis.result.AnalysisResult;
import com.mnk.identipatia.audit.*;
import com.mnk.identipatia.reporting.service.AnalysisReportContextService;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Field;
import java.time.*;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class AnalysisAttemptAuditTest {
    private final AnalysisRepository analyses = mock(AnalysisRepository.class);
    private final AnalysisInputRepository inputs = mock(AnalysisInputRepository.class);
    private final AnalysisPdfDocumentRepository pdfs = mock(AnalysisPdfDocumentRepository.class);
    private final AnalysisImageDocumentRepository images = mock(AnalysisImageDocumentRepository.class);
    private final AiInvocationRepository invocations = mock(AiInvocationRepository.class);
    private final StoredAnalysisResultRepository results = mock(StoredAnalysisResultRepository.class);
    private final AnalysisReportContextService contexts = mock(AnalysisReportContextService.class);
    private final OutputSchemaRegistry schemas = mock(OutputSchemaRegistry.class);
    private final Instant now = Instant.parse("2026-12-18T10:00:00Z");
    private final Clock clock = Clock.fixed(now, ZoneOffset.UTC);
    private final ObjectMapper mapper = spy(new ObjectMapper());
    private final AnalysisAttemptService service = new AnalysisAttemptService(analyses, inputs, pdfs, images,
            invocations, results, new PromptRenderer(new PromptRegistry()), schemas,
            properties(), mapper, clock, contexts, new JpaAuditAdapter(new AuditValuesFactory(clock)),
            new TechnicalIdentityProvider(() -> "worker-host"));

    @Test
    void preparationFailureBeforeProviderAndLeaseLossPreserveInsertAudit() throws Exception {
        UUID id = UUID.randomUUID();
        Analysis analysis = leased(id);
        when(analyses.findByAnalysisIdAndLeaseOwnerAndStatus(id, "worker-1", AnalysisStatus.ANALYZING))
                .thenReturn(Optional.of(analysis));
        service.failClaimedWithoutInvocation(id, "worker-1");
        assertThat(analysis.getStatus()).isEqualTo(AnalysisStatus.FAILED);
        assertUpdate(analysis);
        verifyNoInteractions(invocations, results, contexts);

        clearInvocations(analyses);
        when(analyses.findByAnalysisIdAndLeaseOwnerAndStatus(id, "other", AnalysisStatus.ANALYZING))
                .thenReturn(Optional.empty());
        assertThatThrownBy(() -> service.failClaimedWithoutInvocation(id, "other"))
                .isInstanceOf(AnalysisLeaseLostException.class);
        verifyNoInteractions(results, contexts);
    }

    @Test
    void actualPreparedAttemptInsertsOneTechnicalInvocationOnly() throws Exception {
        UUID id = UUID.randomUUID();
        Analysis analysis = leased(id);
        analysis.setInputType(AnalysisInputType.TEXT);
        AnalysisInput input = new AnalysisInput();
        input.setAnalysisId(id);
        input.setProcessedText("Descripción técnica");
        input.setSourceMetadata(new ObjectMapper().createObjectNode());
        when(analyses.findByAnalysisIdAndLeaseOwnerAndStatus(id, "worker-1", AnalysisStatus.ANALYZING))
                .thenReturn(Optional.of(analysis));
        when(invocations.findFirstByAnalysisIdAndStatusOrderByAttemptNumberDesc(id, AiInvocationStatus.STARTED))
                .thenReturn(Optional.empty());
        when(invocations.countByAnalysisId(id)).thenReturn(0L);
        when(inputs.findById(id)).thenReturn(Optional.of(input));
        when(schemas.load("analysis-result", "3.0")).thenReturn(
                new StructuredOutputDefinition("analysis-result", "3.0",
                        new ObjectMapper().createObjectNode(), true));
        GenerativeAiProvider provider = mock(GenerativeAiProvider.class);
        when(provider.providerId()).thenReturn("test-provider");

        var prepared = service.prepare(id, "worker-1", provider).orElseThrow();
        var saved = org.mockito.ArgumentCaptor.forClass(AiInvocation.class);
        verify(invocations, times(1)).saveAndFlush(saved.capture());
        assertThat(prepared.invocationId()).isEqualTo(saved.getValue().getInvocationId());
        assertThat(saved.getValue().getAttemptNumber()).isEqualTo(1);
        assertThat(saved.getValue().getStatus()).isEqualTo(AiInvocationStatus.STARTED);
        assertThat(field("insertionActor").get(saved.getValue())).isEqualTo("PRC:ANALYSIS_WORKER");
        assertThat(field("insertionHost").get(saved.getValue())).isEqualTo("worker-host");
        assertThat(field("updateActor").get(saved.getValue())).isNull();
        assertThat(analysis.getStatus()).isEqualTo(AnalysisStatus.ANALYZING);
        verifyNoInteractions(results, contexts);
    }

    @Test
    void recoveryAbandonsOnlyStartedInvocationAndStampsTerminalAnalysis() throws Exception {
        UUID id = UUID.randomUUID();
        Analysis analysis = leased(id);
        AiInvocation stale = started(id);
        when(analyses.findByAnalysisIdAndLeaseOwnerAndStatus(id, "worker-1", AnalysisStatus.ANALYZING))
                .thenReturn(Optional.of(analysis));
        when(invocations.findFirstByAnalysisIdAndStatusOrderByAttemptNumberDesc(id, AiInvocationStatus.STARTED))
                .thenReturn(Optional.of(stale));
        when(invocations.countByAnalysisId(id)).thenReturn(2L);

        assertThat(service.prepare(id, "worker-1", mock(GenerativeAiProvider.class))).isEmpty();
        assertThat(stale.getStatus()).isEqualTo(AiInvocationStatus.ABANDONED);
        assertUpdate(stale);
        assertThat(analysis.getStatus()).isEqualTo(AnalysisStatus.FAILED);
        assertUpdate(analysis);
        verifyNoInteractions(results, contexts);
    }

    @Test
    void successfulCompletionStampsInvocationResultAndHistoricalSnapshot() throws Exception {
        UUID id = UUID.randomUUID();
        UUID invocationId = UUID.randomUUID();
        Analysis analysis = leased(id);
        AiInvocation invocation = started(id);
        invocation.setInvocationId(invocationId);
        when(analyses.findByAnalysisIdAndLeaseOwnerAndStatus(id, "worker-1", AnalysisStatus.ANALYZING))
                .thenReturn(Optional.of(analysis));
        when(invocations.findById(invocationId)).thenReturn(Optional.of(invocation));
        AnalysisResult result = mock(AnalysisResult.class);
        when(result.schemaVersion()).thenReturn("analysis-result/3.0");
        doReturn(new ObjectMapper().createObjectNode()).when(mapper).valueToTree(result);
        var response = new GenerativeAiResponse(new ProviderExecution("provider", "model", null),
                new ObjectMapper().createObjectNode(), new ObjectMapper().createObjectNode(),
                new TokenUsage(1L, 2L, 3L, null), "STOP", 20);

        service.succeed(id, invocationId, "worker-1", response, result);
        assertThat(invocation.getStatus()).isEqualTo(AiInvocationStatus.SUCCEEDED);
        assertUpdate(invocation);
        var stored = org.mockito.ArgumentCaptor.forClass(StoredAnalysisResult.class);
        verify(results).save(stored.capture());
        assertThat(stored.getValue().getAnalysisId()).isEqualTo(id);
        assertThat(field("insertionActor").get(stored.getValue())).isEqualTo("PRC:ANALYSIS_WORKER");
        assertThat(field("updateActor").get(stored.getValue())).isNull();
        verify(contexts).bindToActiveDisclaimer(eq(id), eq(now), eq("analysis-result/3.0"),
                argThat(audit -> audit.actor().equals("PRC:ANALYSIS_WORKER")
                        && audit.host().equals("worker-host")));
        assertThat(analysis.getStatus()).isEqualTo(AnalysisStatus.COMPLETED);
        assertUpdate(analysis);
    }

    @Test
    void retryableProviderFailureStampsAttemptAndPreservesRetryWindow() throws Exception {
        UUID id = UUID.randomUUID();
        UUID invocationId = UUID.randomUUID();
        Analysis analysis = leased(id);
        AiInvocation invocation = started(id);
        invocation.setInvocationId(invocationId);
        when(analyses.findByAnalysisIdAndLeaseOwnerAndStatus(id, "worker-1", AnalysisStatus.ANALYZING))
                .thenReturn(Optional.of(analysis));
        when(invocations.findById(invocationId)).thenReturn(Optional.of(invocation));

        service.fail(id, invocationId, 1, "worker-1", AnalysisFailureCode.AI_TIMEOUT,
                AiInvocationStatus.TIMED_OUT, true, "temporary failure");
        assertThat(invocation.getStatus()).isEqualTo(AiInvocationStatus.TIMED_OUT);
        assertUpdate(invocation);
        assertThat(analysis.getStatus()).isEqualTo(AnalysisStatus.ANALYZING);
        assertThat(analysis.getNextAttemptAt()).isEqualTo(now.plusSeconds(5));
        assertThat(analysis.getLeaseOwner()).isNull();
        assertUpdate(analysis);
        verifyNoInteractions(results, contexts);
    }

    private Analysis leased(UUID id) {
        Analysis analysis = new Analysis();
        analysis.setAnalysisId(id);
        analysis.setStatus(AnalysisStatus.ANALYZING);
        analysis.setLeaseOwner("worker-1");
        analysis.setLeaseUntil(now.plusSeconds(60));
        analysis.setInsertionAudit(new AuditStamp("ADM:1", now.minusSeconds(60), "192.0.2.1"));
        return analysis;
    }

    private AiInvocation started(UUID id) {
        AiInvocation invocation = new AiInvocation();
        invocation.setInvocationId(UUID.randomUUID());
        invocation.setAnalysisId(id);
        invocation.setStatus(AiInvocationStatus.STARTED);
        invocation.setInsertionAudit(new AuditStamp("PRC:ANALYSIS_WORKER", now.minusSeconds(1), "worker-host"));
        return invocation;
    }

    private void assertUpdate(JpaAuditFields row) throws Exception {
        assertThat(field("updateActor").get(row)).isEqualTo("PRC:ANALYSIS_WORKER");
        assertThat(field("updateAt").get(row)).isEqualTo(now);
        assertThat(field("updateHost").get(row)).isEqualTo("worker-host");
        assertThat(field("insertionActor").get(row)).isNotNull();
    }

    private static Field field(String name) throws Exception {
        Field field = JpaAuditFields.class.getDeclaredField(name);
        field.setAccessible(true);
        return field;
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
