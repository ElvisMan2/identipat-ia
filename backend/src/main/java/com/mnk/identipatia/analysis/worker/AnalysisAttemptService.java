package com.mnk.identipatia.analysis.worker;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.mnk.identipatia.ai.GenerativeAiProvider;
import com.mnk.identipatia.ai.exception.GenerativeAiException;
import com.mnk.identipatia.ai.model.GenerationOptions;
import com.mnk.identipatia.ai.model.AiAttachment;
import com.mnk.identipatia.ai.model.GenerativeAiRequest;
import com.mnk.identipatia.ai.model.GenerativeAiResponse;
import com.mnk.identipatia.ai.model.PromptReference;
import com.mnk.identipatia.ai.model.RenderedPrompt;
import com.mnk.identipatia.ai.model.StructuredOutputDefinition;
import com.mnk.identipatia.ai.model.TokenUsage;
import com.mnk.identipatia.ai.prompt.PromptRenderer;
import com.mnk.identipatia.ai.schema.OutputSchemaRegistry;
import com.mnk.identipatia.analysis.config.AnalysisProperties;
import com.mnk.identipatia.analysis.model.AiInvocation;
import com.mnk.identipatia.analysis.model.AiInvocationStatus;
import com.mnk.identipatia.analysis.model.Analysis;
import com.mnk.identipatia.analysis.model.AnalysisFailureCode;
import com.mnk.identipatia.analysis.model.AnalysisInput;
import com.mnk.identipatia.analysis.model.AnalysisInputType;
import com.mnk.identipatia.analysis.model.AnalysisPdfDocument;
import com.mnk.identipatia.analysis.model.AnalysisImageDocument;
import com.mnk.identipatia.analysis.model.AnalysisStatus;
import com.mnk.identipatia.analysis.model.StoredAnalysisResult;
import com.mnk.identipatia.analysis.repository.AiInvocationRepository;
import com.mnk.identipatia.analysis.repository.AnalysisInputRepository;
import com.mnk.identipatia.analysis.repository.AnalysisPdfDocumentRepository;
import com.mnk.identipatia.analysis.repository.AnalysisImageDocumentRepository;
import com.mnk.identipatia.analysis.repository.AnalysisRepository;
import com.mnk.identipatia.analysis.repository.StoredAnalysisResultRepository;
import com.mnk.identipatia.analysis.result.AnalysisResult;
import com.mnk.identipatia.reporting.service.AnalysisReportContextService;
import com.mnk.identipatia.audit.AuditContext;
import com.mnk.identipatia.audit.JpaAuditAdapter;
import com.mnk.identipatia.audit.TechnicalActor;
import com.mnk.identipatia.audit.TechnicalIdentityProvider;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.Instant;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

@Service
public class AnalysisAttemptService {
    static final PromptReference TEXT_PROMPT = new PromptReference("intellectual-property-analysis", "0.5.3");
    static final PromptReference PDF_PROMPT = new PromptReference("intellectual-property-analysis", "0.7");
    static final PromptReference IMAGE_PROMPT = new PromptReference("intellectual-property-image-analysis", "1.2");
    static final String SCHEMA_ID = "analysis-result";
    static final String SCHEMA_VERSION = "3.0";
    private static final String WORKER_LEASE_LOST = "WORKER_LEASE_LOST";
    private static final String WORKER_LEASE_LOST_MESSAGE = "The previous worker lease expired before completion";
    private static final String MAX_ATTEMPTS_MESSAGE = "The analysis could not be completed within the configured attempt limit";

    private final AnalysisRepository analysisRepository;
    private final AnalysisInputRepository inputRepository;
    private final AnalysisPdfDocumentRepository pdfDocumentRepository;
    private final AnalysisImageDocumentRepository imageDocumentRepository;
    private final AiInvocationRepository invocationRepository;
    private final StoredAnalysisResultRepository resultRepository;
    private final PromptRenderer promptRenderer;
    private final OutputSchemaRegistry schemaRegistry;
    private final AnalysisProperties properties;
    private final ObjectMapper objectMapper;
    private final Clock clock;
    private final AnalysisReportContextService reportContextService;
    private final JpaAuditAdapter auditAdapter;
    private final TechnicalIdentityProvider technicalIdentity;

    public AnalysisAttemptService(
            AnalysisRepository analysisRepository,
            AnalysisInputRepository inputRepository,
            AnalysisPdfDocumentRepository pdfDocumentRepository,
            AnalysisImageDocumentRepository imageDocumentRepository,
            AiInvocationRepository invocationRepository,
            StoredAnalysisResultRepository resultRepository,
            PromptRenderer promptRenderer,
            OutputSchemaRegistry schemaRegistry,
            AnalysisProperties properties,
            ObjectMapper objectMapper,
            Clock clock,
            AnalysisReportContextService reportContextService,
            JpaAuditAdapter auditAdapter,
            TechnicalIdentityProvider technicalIdentity) {
        this.analysisRepository = analysisRepository;
        this.inputRepository = inputRepository;
        this.pdfDocumentRepository = pdfDocumentRepository;
        this.imageDocumentRepository = imageDocumentRepository;
        this.invocationRepository = invocationRepository;
        this.resultRepository = resultRepository;
        this.promptRenderer = promptRenderer;
        this.schemaRegistry = schemaRegistry;
        this.properties = properties;
        this.objectMapper = objectMapper;
        this.clock = clock;
        this.reportContextService = reportContextService;
        this.auditAdapter = auditAdapter;
        this.technicalIdentity = technicalIdentity;
    }

    @Transactional
    public Optional<AttemptContext> prepare(UUID analysisId, String workerId, GenerativeAiProvider provider) {
        Instant now = clock.instant();
        Analysis analysis = requireActiveLease(analysisId, workerId, now);
        AuditContext audit = workerAudit();
        invocationRepository.findFirstByAnalysisIdAndStatusOrderByAttemptNumberDesc(
                        analysisId, AiInvocationStatus.STARTED)
                .ifPresent(stale -> abandon(stale, now, audit));

        long previousAttempts = invocationRepository.countByAnalysisId(analysisId);
        if (previousAttempts >= properties.maxAttempts()) {
            failAnalysis(analysis, AnalysisFailureCode.WORKER_PROCESSING_ERROR, MAX_ATTEMPTS_MESSAGE, now);
            clearLease(analysis);
            analysis.setUpdatedAt(now);
            auditAdapter.update(analysis, audit);
            return Optional.empty();
        }

        AnalysisInput input = inputRepository.findById(analysisId)
                .orElseThrow(() -> new IllegalStateException("Analysis input is missing"));
        PreparedInput prepared = prepareInput(analysis, input, provider, now, audit);
        if (prepared == null) {
            return Optional.empty();
        }
        RenderedPrompt rendered = prepared.rendered();
        StructuredOutputDefinition output = schemaRegistry.load(SCHEMA_ID, SCHEMA_VERSION);
        GenerationOptions options = new GenerationOptions(properties.aiMaxOutputTokens(), null);

        AiInvocation invocation = new AiInvocation();
        invocation.setInvocationId(UUID.randomUUID());
        invocation.setAnalysisId(analysisId);
        invocation.setAttemptNumber(Math.toIntExact(previousAttempts + 1));
        invocation.setStatus(AiInvocationStatus.STARTED);
        invocation.setProvider(provider.providerId());
        invocation.setPromptId(rendered.reference().promptId());
        invocation.setPromptVersion(rendered.reference().version());
        invocation.setTemplateHash(rendered.templateHash());
        invocation.setRenderedHash(rendered.renderedHash());
        invocation.setRenderedPromptSnapshot(rendered.renderedSnapshot());
        invocation.setOutputSchemaId(output.schemaId());
        invocation.setOutputSchemaVersion(output.schemaVersion());
        invocation.setRequestParameters(requestParameters(options, analysis, input, prepared.attachments()));
        invocation.setCreatedAt(now);
        auditAdapter.insert(invocation, audit);
        invocationRepository.saveAndFlush(invocation);

        return Optional.of(new AttemptContext(invocation.getInvocationId(), invocation.getAttemptNumber(),
                new GenerativeAiRequest(rendered, output, options, prepared.attachments())));
    }

    private PreparedInput prepareInput(
            Analysis analysis, AnalysisInput input, GenerativeAiProvider provider, Instant now,
            AuditContext audit) {
        return switch (analysis.getInputType()) {
            case TEXT, AUDIO -> prepareTextInput(input);
            case PDF -> preparePdfInput(analysis, input, provider, now, audit);
            case IMAGE -> prepareImageInput(analysis, input, provider, now, audit);
        };
    }

    private PreparedInput prepareTextInput(AnalysisInput input) {
        if (input.getProcessedText() == null) {
            throw new IllegalStateException("Textual analysis input is missing");
        }
        return new PreparedInput(promptRenderer.render(TEXT_PROMPT,
                Map.of("USER_DESCRIPTION", input.getProcessedText())), List.of());
    }

    private PreparedInput preparePdfInput(Analysis analysis, AnalysisInput input,
            GenerativeAiProvider provider, Instant now, AuditContext audit) {
        if (!provider.supportsAttachment("application/pdf")) {
            failPreparation(analysis, AnalysisFailureCode.AI_INVALID_REQUEST,
                    "The active provider does not support PDF attachments", now, audit);
            return null;
        }
        AnalysisPdfDocument document = pdfDocumentRepository.findById(analysis.getAnalysisId()).orElse(null);
        if (document == null || !validPdfDocument(document, input)) {
            failPreparation(analysis, AnalysisFailureCode.PDF_DOCUMENT_UNAVAILABLE,
                    "The durable PDF document is missing or failed its integrity check", now, audit);
            return null;
        }
        return new PreparedInput(
                promptRenderer.render(PDF_PROMPT, Map.of()),
                List.of(new AiAttachment(document.getMediaType(), document.getContent())));
    }

    private PreparedInput prepareImageInput(Analysis analysis, AnalysisInput input,
            GenerativeAiProvider provider, Instant now, AuditContext audit) {
        AnalysisImageDocument document = imageDocumentRepository.findById(analysis.getAnalysisId()).orElse(null);
        if (document == null || !validImageDocument(document, input)) {
            failPreparation(analysis, AnalysisFailureCode.IMAGE_DOCUMENT_UNAVAILABLE,
                    "The durable image document is missing or failed its integrity check", now, audit);
            return null;
        }
        if (!provider.supportsAttachment(document.getMediaType())) {
            failPreparation(analysis, AnalysisFailureCode.AI_INVALID_REQUEST,
                    "The active provider does not support image attachments", now, audit);
            return null;
        }
        String description = input.getProcessedText();
        if (description == null || description.isBlank()) {
            description = "No se proporcionó una descripción adicional";
        }
        return new PreparedInput(promptRenderer.render(IMAGE_PROMPT,
                Map.of("USER_DESCRIPTION", description)),
                List.of(new AiAttachment(document.getMediaType(), document.getContent())));
    }

    private boolean validImageDocument(AnalysisImageDocument document, AnalysisInput input) {
        byte[] content = document.getContent();
        if (content == null || content.length == 0
                || !("image/jpeg".equals(document.getMediaType()) || "image/png".equals(document.getMediaType()))
                || document.getSizeBytes() != content.length
                || document.getSizeBytes() > properties.image().maxFileSizeBytes()
                || document.getOriginalSizeBytes() <= 0
                || document.getOriginalSizeBytes() > properties.image().maxFileSizeBytes()
                || document.getSha256() == null || !document.getSha256().equals(sha256(content))
                || document.getOriginalSha256() == null
                || document.getNormalizationVersion() == null
                || document.getWidth() <= 0 || document.getHeight() <= 0
                || (long) document.getWidth() * document.getHeight() > properties.image().maxPixels()
                || !validImageSignature(content, document.getMediaType())) {
            return false;
        }
        JsonNode metadata = input.getSourceMetadata();
        return metadata != null
                && document.getMediaType().equals(metadata.path("mediaType").asText())
                && document.getMediaType().equals(metadata.path("originalMediaType").asText())
                && document.getSizeBytes() == metadata.path("sizeBytes").asLong(-1)
                && document.getSha256().equals(metadata.path("sha256").asText())
                && document.getOriginalSizeBytes() == metadata.path("originalSizeBytes").asLong(-1)
                && document.getOriginalSha256().equals(metadata.path("originalSha256").asText())
                && document.getWidth() == metadata.path("width").asInt(-1)
                && document.getHeight() == metadata.path("height").asInt(-1)
                && document.getNormalizationVersion().equals(metadata.path("normalizationVersion").asText());
    }

    private static boolean validImageSignature(byte[] content, String mediaType) {
        if ("image/jpeg".equals(mediaType)) {
            return content.length >= 3 && (content[0] & 0xff) == 0xff
                    && (content[1] & 0xff) == 0xd8 && (content[2] & 0xff) == 0xff;
        }
        byte[] signature = {(byte) 0x89, 'P', 'N', 'G', 13, 10, 26, 10};
        if (content.length < signature.length) {
            return false;
        }
        for (int index = 0; index < signature.length; index++) {
            if (content[index] != signature[index]) {
                return false;
            }
        }
        return true;
    }

    private static boolean validPdfDocument(AnalysisPdfDocument document, AnalysisInput input) {
        byte[] content = document.getContent();
        if (content == null || content.length == 0
                || !"application/pdf".equals(document.getMediaType())
                || document.getSizeBytes() != content.length
                || !document.getSha256().equals(sha256(content))) {
            return false;
        }
        JsonNode metadata = input.getSourceMetadata();
        return metadata != null
                && document.getSha256().equals(metadata.path("sha256").asText())
                && document.getSizeBytes() == metadata.path("sizeBytes").asLong(-1);
    }

    private void failPreparation(
            Analysis analysis, AnalysisFailureCode code, String message, Instant now, AuditContext audit) {
        failAnalysis(analysis, code, message, now);
        clearLease(analysis);
        analysis.setUpdatedAt(now);
        auditAdapter.update(analysis, audit);
    }

    @Transactional
    public void succeed(UUID analysisId, UUID invocationId, String workerId,
            GenerativeAiResponse response, AnalysisResult result) {
        Instant now = clock.instant();
        Analysis analysis = requireActiveLease(analysisId, workerId, now);
        AiInvocation invocation = requireStartedInvocation(invocationId, analysisId);
        AuditContext audit = workerAudit();

        invocation.setStatus(AiInvocationStatus.SUCCEEDED);
        invocation.setProvider(response.provider().provider());
        invocation.setModel(response.provider().model());
        invocation.setProviderRequestId(response.provider().providerRequestId());
        invocation.setRawProviderResponse(response.rawProviderResponse());
        invocation.setStructuredProviderResponse(response.structuredOutput());
        TokenUsage usage = response.tokenUsage();
        invocation.setInputTokens(usage.inputTokens());
        invocation.setOutputTokens(usage.outputTokens());
        invocation.setTotalTokens(usage.totalTokens());
        invocation.setTokenUsage(tokenUsage(usage));
        invocation.setLatencyMs(response.latencyMs());
        invocation.setFinishReason(response.finishReason());
        invocation.setRetryable(false);
        invocation.setCompletedAt(now);
        auditAdapter.update(invocation, audit);

        StoredAnalysisResult stored = new StoredAnalysisResult();
        stored.setAnalysisId(analysisId);
        stored.setSchemaVersion(result.schemaVersion());
        stored.setResultJson(objectMapper.valueToTree(result));
        stored.setCreatedAt(now);
        auditAdapter.insert(stored, audit);
        resultRepository.save(stored);

        reportContextService.bindToActiveDisclaimer(analysisId, now, result.schemaVersion(), audit);

        analysis.setStatus(AnalysisStatus.COMPLETED);
        analysis.setCompletedAt(now);
        analysis.setFailedAt(null);
        analysis.setFailureCode(null);
        analysis.setFailureMessage(null);
        analysis.setNextAttemptAt(null);
        clearLease(analysis);
        analysis.setUpdatedAt(now);
        auditAdapter.update(analysis, audit);
    }

    @Transactional
    public void fail(UUID analysisId, UUID invocationId, int attemptNumber, String workerId,
            AnalysisFailureCode code, AiInvocationStatus invocationStatus,
            boolean retryable, String sanitizedMessage) {
        fail(analysisId, invocationId, attemptNumber, workerId, code, invocationStatus,
                retryable, sanitizedMessage, null);
    }

    @Transactional
    public void fail(UUID analysisId, UUID invocationId, int attemptNumber, String workerId,
            AnalysisFailureCode code, AiInvocationStatus invocationStatus,
            boolean retryable, String sanitizedMessage, String finishReason) {
        Instant now = clock.instant();
        Analysis analysis = requireActiveLease(analysisId, workerId, now);
        AiInvocation invocation = requireStartedInvocation(invocationId, analysisId);
        AuditContext audit = workerAudit();
        invocation.setStatus(invocationStatus);
        invocation.setErrorCode(code.name());
        invocation.setErrorMessage(sanitizedMessage);
        invocation.setFinishReason(finishReason);
        invocation.setRetryable(retryable);
        invocation.setCompletedAt(now);
        auditAdapter.update(invocation, audit);

        if (retryable && attemptNumber < properties.maxAttempts()) {
            analysis.setStatus(AnalysisStatus.ANALYZING);
            analysis.setNextAttemptAt(now.plus(properties.retryDelay()));
            analysis.setFailureCode(null);
            analysis.setFailureMessage(null);
        } else {
            failAnalysis(analysis, code, sanitizedMessage, now);
        }
        clearLease(analysis);
        analysis.setUpdatedAt(now);
        auditAdapter.update(analysis, audit);
    }

    @Transactional
    public void failClaimedWithoutInvocation(UUID analysisId, String workerId) {
        Instant now = clock.instant();
        Analysis analysis = requireActiveLease(analysisId, workerId, now);
        AuditContext audit = workerAudit();
        failAnalysis(analysis, AnalysisFailureCode.WORKER_PROCESSING_ERROR,
                "The analysis worker could not prepare the request", now);
        clearLease(analysis);
        analysis.setUpdatedAt(now);
        auditAdapter.update(analysis, audit);
    }

    private Analysis requireActiveLease(UUID analysisId, String workerId, Instant now) {
        Analysis analysis = analysisRepository.findByAnalysisIdAndLeaseOwnerAndStatus(
                        analysisId, workerId, AnalysisStatus.ANALYZING)
                .orElseThrow(AnalysisLeaseLostException::new);
        if (analysis.getLeaseUntil() == null || !now.isBefore(analysis.getLeaseUntil())) {
            throw new AnalysisLeaseLostException();
        }
        return analysis;
    }

    private AiInvocation requireStartedInvocation(UUID invocationId, UUID analysisId) {
        AiInvocation invocation = invocationRepository.findById(invocationId)
                .orElseThrow(() -> new IllegalStateException("AI invocation is missing"));
        if (!analysisId.equals(invocation.getAnalysisId()) || invocation.getStatus() != AiInvocationStatus.STARTED) {
            throw new IllegalStateException("AI invocation is not active");
        }
        return invocation;
    }

    private void abandon(AiInvocation invocation, Instant now, AuditContext audit) {
        invocation.setStatus(AiInvocationStatus.ABANDONED);
        invocation.setCompletedAt(now);
        invocation.setErrorCode(WORKER_LEASE_LOST);
        invocation.setErrorMessage(WORKER_LEASE_LOST_MESSAGE);
        invocation.setRetryable(true);
        auditAdapter.update(invocation, audit);
    }

    private AuditContext workerAudit() {
        return AuditContext.process(TechnicalActor.ANALYSIS_WORKER, technicalIdentity);
    }

    private void failAnalysis(Analysis analysis, AnalysisFailureCode code, String message, Instant now) {
        analysis.setStatus(AnalysisStatus.FAILED);
        analysis.setFailedAt(now);
        analysis.setFailureCode(code.name());
        analysis.setFailureMessage(message);
        analysis.setNextAttemptAt(null);
    }

    private static void clearLease(Analysis analysis) {
        analysis.setLeaseOwner(null);
        analysis.setLeaseUntil(null);
    }

    private ObjectNode requestParameters(
            GenerationOptions options,
            Analysis analysis,
            AnalysisInput input,
            List<AiAttachment> attachments) {
        ObjectNode parameters = objectMapper.createObjectNode();
        parameters.put("maxOutputTokens", options.maxOutputTokens());
        parameters.putNull("temperature");
        parameters.put("inputType", analysis.getInputType().name());
        parameters.put("attachmentCount", attachments.size());
        if (analysis.getInputType() == AnalysisInputType.PDF) {
            JsonNode metadata = input.getSourceMetadata();
            parameters.put("attachmentMediaType", "application/pdf");
            parameters.put("attachmentSizeBytes", metadata.path("sizeBytes").asLong());
            parameters.put("attachmentSha256", metadata.path("sha256").asText());
            parameters.put("pageCount", metadata.path("pageCount").asInt());
        }
        if (analysis.getInputType() == AnalysisInputType.IMAGE) {
            JsonNode metadata = input.getSourceMetadata();
            parameters.put("attachmentMediaType", metadata.path("mediaType").asText());
            parameters.put("attachmentSizeBytes", metadata.path("sizeBytes").asLong());
            parameters.put("attachmentSha256", metadata.path("sha256").asText());
            parameters.put("width", metadata.path("width").asInt());
            parameters.put("height", metadata.path("height").asInt());
            parameters.put("normalizationVersion", metadata.path("normalizationVersion").asText());
        }
        return parameters;
    }

    private static String sha256(byte[] bytes) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
        } catch (NoSuchAlgorithmException exception) {
            throw new IllegalStateException("SHA-256 is unavailable", exception);
        }
    }

    private JsonNode tokenUsage(TokenUsage usage) {
        ObjectNode node = objectMapper.createObjectNode();
        putNullable(node, "inputTokens", usage.inputTokens());
        putNullable(node, "outputTokens", usage.outputTokens());
        putNullable(node, "totalTokens", usage.totalTokens());
        node.set("providerDetails", usage.providerDetails());
        return node;
    }

    private static void putNullable(ObjectNode node, String name, Long value) {
        if (value == null) {
            node.putNull(name);
        } else {
            node.put(name, value);
        }
    }

    public record AttemptContext(UUID invocationId, int attemptNumber, GenerativeAiRequest request) {
    }

    private record PreparedInput(RenderedPrompt rendered, List<AiAttachment> attachments) {
    }
}
