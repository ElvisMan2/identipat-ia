package com.mnk.identipatia.analysis;

import com.mnk.identipatia.provisioning.e.EIsolatedDatabase;
import com.mnk.identipatia.provisioning.e.EV18Fixtures;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.junit.jupiter.api.AfterEach;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.mnk.identipatia.ai.GenerativeAiProvider;
import com.mnk.identipatia.ai.config.AiProperties;
import com.mnk.identipatia.ai.exception.GenerativeAiErrorType;
import com.mnk.identipatia.ai.exception.GenerativeAiException;
import com.mnk.identipatia.ai.model.GenerativeAiResponse;
import com.mnk.identipatia.ai.model.GenerativeAiRequest;
import com.mnk.identipatia.ai.model.ProviderExecution;
import com.mnk.identipatia.ai.model.TokenUsage;
import com.mnk.identipatia.analysis.model.Analysis;
import com.mnk.identipatia.analysis.model.AnalysisInput;
import com.mnk.identipatia.analysis.model.AnalysisInputType;
import com.mnk.identipatia.analysis.model.AnalysisStatus;
import com.mnk.identipatia.analysis.repository.AiInvocationRepository;
import com.mnk.identipatia.analysis.repository.AnalysisInputRepository;
import com.mnk.identipatia.analysis.repository.AnalysisPdfDocumentRepository;
import com.mnk.identipatia.analysis.repository.AnalysisRepository;
import com.mnk.identipatia.analysis.repository.StoredAnalysisResultRepository;
import com.mnk.identipatia.analysis.service.AnalysisPdfRetentionService;
import com.mnk.identipatia.analysis.worker.AnalysisWorker;
import com.mnk.identipatia.model.StandardSession;
import com.mnk.identipatia.model.User;
import com.mnk.identipatia.legal.repository.LegalDocumentHistoryRepository;
import com.mnk.identipatia.legal.repository.LegalDocumentRepository;
import com.mnk.identipatia.legal.repository.UserTermsAcceptanceRepository;
import com.mnk.identipatia.preprocessing.client.PdfInspectionResponse;
import com.mnk.identipatia.preprocessing.client.PreprocessingPdfException;
import com.mnk.identipatia.preprocessing.client.PreprocessingServiceClient;
import com.mnk.identipatia.preprocessing.client.PreprocessingServiceUnavailableException;
import com.mnk.identipatia.repository.ConsentEventRepository;
import com.mnk.identipatia.repository.StandardSessionRepository;
import com.mnk.identipatia.repository.UserRepository;
import com.mnk.identipatia.service.JwtService;
import com.mnk.identipatia.reporting.repository.AnalysisReportContextRepository;
import jakarta.servlet.http.Cookie;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.reset;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest(properties = {
        "app.ai.enabled=true",
        "app.ai.provider=openai",
        "app.ai.openai.api-key=test-key-never-sent",
        "app.ai.openai.model=test-model",
        "app.analysis.worker-enabled=false",
        "app.analysis.pdf.max-file-size-bytes=64",
        "app.analysis.pdf.max-pages=2"
})
@AutoConfigureMockMvc
@ActiveProfiles("test")
@org.junit.jupiter.api.parallel.ResourceLock("IDENTIPAT_E_PORT")
@org.junit.jupiter.api.parallel.Execution(org.junit.jupiter.api.parallel.ExecutionMode.SAME_THREAD)
@org.springframework.test.annotation.DirtiesContext(classMode = org.springframework.test.annotation.DirtiesContext.ClassMode.AFTER_EACH_TEST_METHOD)
class PdfAnalysisIntegrationTest {
    private static final byte[] VALID_PDF = "%PDF-valid".getBytes(StandardCharsets.US_ASCII);
    private static final String EXTRACTED_TEXT =
            "  Descripción técnica extraída del documento PDF para el análisis.  ";

    private static EIsolatedDatabase database;
    private static final java.util.concurrent.atomic.AtomicInteger SCENARIO =
            new java.util.concurrent.atomic.AtomicInteger();

    @DynamicPropertySource
    static void provision(DynamicPropertyRegistry registry) throws Exception {
        database = EIsolatedDatabase.open("pdf_analysis_" + SCENARIO.incrementAndGet());
        database.register(registry);
    }

    @AfterEach
    void closeDatabase() {
        if (database != null) { database.close(); database = null; }
    }

    private EV18Fixtures fixtures() { return new EV18Fixtures(database); }

    @Autowired MockMvc mockMvc;
    @Autowired ObjectMapper objectMapper;
    @Autowired UserRepository userRepository;
    @Autowired StandardSessionRepository sessionRepository;
    @Autowired ConsentEventRepository consentRepository;
    @Autowired UserTermsAcceptanceRepository acceptanceRepository;
    @Autowired LegalDocumentRepository legalDocumentRepository;
    @Autowired LegalDocumentHistoryRepository legalHistoryRepository;
    @Autowired AnalysisRepository analysisRepository;
    @Autowired AnalysisInputRepository inputRepository;
    @Autowired AnalysisPdfDocumentRepository pdfDocumentRepository;
    @Autowired AiInvocationRepository invocationRepository;
    @Autowired StoredAnalysisResultRepository resultRepository;
    @Autowired AnalysisReportContextRepository reportContextRepository;
    @Autowired AnalysisWorker worker;
    @Autowired AnalysisPdfRetentionService pdfRetentionService;
    @Autowired JwtService jwtService;
    @Autowired JdbcTemplate jdbcTemplate;

    @MockBean GenerativeAiProvider provider;
    @MockBean PreprocessingServiceClient preprocessingClient;
    @MockBean AiProperties aiProperties;

    @BeforeEach
    void resetState() {
        reset(provider, preprocessingClient, aiProperties);
        when(provider.providerId()).thenReturn("fake");
        when(provider.supportsAttachment("application/pdf")).thenReturn(true);
        when(aiProperties.enabled()).thenReturn(true);
        when(preprocessingClient.inspectPdf(any(byte[].class))).thenReturn(inspection(true, 1));
    }

    @Test
    void acceptedPdfReplayDoesNotInvokePreprocessingTwice() throws Exception {
        Browser browser = browser(true);
        String key = UUID.randomUUID().toString();

        MvcResult first = postPdf(browser, pdf(VALID_PDF, MediaType.APPLICATION_PDF_VALUE), key)
                .andExpect(status().isAccepted()).andReturn();
        MvcResult replay = postPdf(browser, pdf(VALID_PDF, MediaType.APPLICATION_PDF_VALUE), key)
                .andExpect(status().isAccepted()).andReturn();

        assertThat(id(replay)).isEqualTo(id(first));
        assertThat(analysisRepository.count()).isEqualTo(1);
        assertThat(pdfDocumentRepository.count()).isEqualTo(1);
        verify(preprocessingClient, org.mockito.Mockito.times(1)).inspectPdf(VALID_PDF);
    }

    @Test
    void failedPdfPreprocessingCanRetrySafelyWithTheSameKey() throws Exception {
        Browser browser = browser(true);
        String key = UUID.randomUUID().toString();
        when(preprocessingClient.inspectPdf(any(byte[].class)))
                .thenThrow(new PreprocessingServiceUnavailableException("timeout"))
                .thenReturn(inspection(true, 1));

        postPdf(browser, pdf(VALID_PDF, MediaType.APPLICATION_PDF_VALUE), key)
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.code").value("PREPROCESSING_SERVICE_UNAVAILABLE"));
        postPdf(browser, pdf(VALID_PDF, MediaType.APPLICATION_PDF_VALUE), key)
                .andExpect(status().isAccepted());

        assertThat(analysisRepository.count()).isEqualTo(1);
        assertThat(jdbcTemplate.queryForObject("""
                SELECT COUNT(*) FROM "USR_IDENTIPAT_IA"."TE_IDEMPOTENCIA_ANALISIS" WHERE "VC_ESTADO" = 'ACCEPTED'
                """, Integer.class)).isEqualTo(1);
        verify(preprocessingClient, org.mockito.Mockito.times(2)).inspectPdf(VALID_PDF);
    }

    @Test
    void standardPdfPersistsMetadataAndUsesExistingWorkerPipeline() throws Exception {
        Browser browser = browser(true);

        MvcResult created = postPdf(browser, pdf(VALID_PDF, MediaType.APPLICATION_PDF_VALUE))
                .andExpect(status().isAccepted())
                .andExpect(header().string(HttpHeaders.RETRY_AFTER, "2"))
                .andExpect(header().string(HttpHeaders.LOCATION,
                        org.hamcrest.Matchers.matchesPattern("/analyses/[0-9a-f-]+")))
                .andExpect(jsonPath("$.status").value("RECEIVED"))
                .andReturn();
        UUID analysisId = id(created);

        Analysis analysis = analysisRepository.findById(analysisId).orElseThrow();
        AnalysisInput input = inputRepository.findById(analysisId).orElseThrow();
        assertThat(analysis.getInputType()).isEqualTo(AnalysisInputType.PDF);
        assertThat(analysis.getConsentEventId()).isNull();
        assertThat(analysis.getTermsAcceptanceId()).isNotNull();
        assertThat(input.getOriginalText()).isNull();
        assertThat(input.getProcessedText()).isNull();
        JsonNode metadata = input.getSourceMetadata();
        assertThat(metadata.path("mediaType").asText()).isEqualTo("application/pdf");
        assertThat(metadata.path("sizeBytes").asLong()).isEqualTo(VALID_PDF.length);
        assertThat(metadata.path("pageCount").asInt()).isEqualTo(1);
        assertThat(metadata.path("characterCount").asInt())
                .isEqualTo(EXTRACTED_TEXT.codePointCount(0, EXTRACTED_TEXT.length()));
        assertThat(metadata.path("hasTextLayer").asBoolean()).isTrue();
        assertThat(metadata.path("extractionMethod").asText()).isEqualTo("TEXT_LAYER");
        assertThat(metadata.path("sha256").asText()).isEqualTo(sha256(VALID_PDF));
        assertThat(metadata.has("filename")).isFalse();
        assertThat(metadata.toString()).doesNotContain("%PDF-");
        var document = pdfDocumentRepository.findById(analysisId).orElseThrow();
        assertThat(document.getContent()).isEqualTo(VALID_PDF);
        assertThat(document.getSha256()).isEqualTo(sha256(VALID_PDF));

        getPdf(browser, analysisId)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.inputType").value("PDF"));

        when(provider.generate(any())).thenReturn(successResponse());
        assertThat(worker.processOneSynchronously()).isTrue();
        assertThat(analysisRepository.findById(analysisId).orElseThrow().getStatus())
                .isEqualTo(AnalysisStatus.COMPLETED);
        var requestCaptor = org.mockito.ArgumentCaptor.forClass(GenerativeAiRequest.class);
        verify(provider).generate(requestCaptor.capture());
        GenerativeAiRequest request = requestCaptor.getValue();
        assertThat(request.prompt().reference().version()).isEqualTo("0.7");
        assertThat(request.output().schemaId()).isEqualTo("analysis-result");
        assertThat(request.output().schemaVersion()).isEqualTo("3.0");
        assertThat(request.attachments()).singleElement().satisfies(attachment -> {
            assertThat(attachment.mediaType()).isEqualTo("application/pdf");
            assertThat(attachment.content()).isEqualTo(VALID_PDF);
        });
        assertThat(request.prompt().renderedSnapshot()).doesNotContain("%PDF-", "JVBER");
        var invocation = invocationRepository.findAllByAnalysisIdOrderByAttemptNumber(analysisId).get(0);
        assertThat(invocation.getPromptVersion()).isEqualTo("0.7");
        assertThat(invocation.getOutputSchemaId()).isEqualTo("analysis-result");
        assertThat(invocation.getOutputSchemaVersion()).isEqualTo("3.0");
        assertThat(invocation.getTemplateHash()).isEqualTo(request.prompt().templateHash());
        assertThat(invocation.getRenderedHash()).isEqualTo(request.prompt().renderedHash());
        assertThat(invocation.getRenderedPromptSnapshot()).isEqualTo(request.prompt().renderedSnapshot());
        assertThat(invocation.getRenderedPromptSnapshot()).doesNotContain("%PDF-", "JVBER");
        assertThat(invocation.getRequestParameters().path("attachmentSha256").asText())
                .isEqualTo(sha256(VALID_PDF));
        assertThat(invocation.getRequestParameters().toString()).doesNotContain("%PDF-", "JVBER");
    }

    @Test
    void retryReloadsTheSameDurablePdfWithoutCreatingAnotherCopy() throws Exception {
        Browser browser = browser(true);
        UUID analysisId = id(postPdf(browser, pdf(VALID_PDF, MediaType.APPLICATION_PDF_VALUE))
                .andExpect(status().isAccepted()).andReturn());
        when(provider.generate(any()))
                .thenThrow(new GenerativeAiException(
                        GenerativeAiErrorType.TIMEOUT, "fake", true,
                        "Synthetic timeout without document content", null))
                .thenReturn(successResponse());

        assertThat(worker.processOneSynchronously()).isTrue();
        assertThat(analysisRepository.findById(analysisId).orElseThrow().getStatus())
                .isEqualTo(AnalysisStatus.ANALYZING);
        assertThat(pdfDocumentRepository.count()).isEqualTo(1);
        jdbcTemplate.update("""
                UPDATE "USR_IDENTIPAT_IA"."TT_ANALISIS"
                SET "DT_PROXIMO_INTENTO" = clock_timestamp() - interval '1 second',
                    "VC_USR_UPD"=?, "DT_FECHA_UPD"=clock_timestamp(), "VC_HOST_UPD"=?
                WHERE "UU_ID_ANALISIS" = ?
                """, fixtures().admin().actor(), fixtures().admin().host(), analysisId);

        assertThat(worker.processOneSynchronously()).isTrue();
        assertThat(analysisRepository.findById(analysisId).orElseThrow().getStatus())
                .isEqualTo(AnalysisStatus.COMPLETED);
        var requests = org.mockito.ArgumentCaptor.forClass(GenerativeAiRequest.class);
        verify(provider, org.mockito.Mockito.times(2)).generate(requests.capture());
        assertThat(requests.getAllValues()).allSatisfy(request ->
                assertThat(request.attachments()).singleElement().satisfies(attachment -> {
                    assertThat(attachment.mediaType()).isEqualTo("application/pdf");
                    assertThat(attachment.content()).isEqualTo(VALID_PDF);
                }));
        assertThat(invocationRepository.count()).isEqualTo(2);
        assertThat(pdfDocumentRepository.count()).isEqualTo(1);
        assertThat(pdfDocumentRepository.findById(analysisId).orElseThrow().getSha256())
                .isEqualTo(sha256(VALID_PDF));
    }

    @Test
    void historicalPdfWithoutBinaryFailsWithControlledPublicError() throws Exception {
        Browser browser = browser(true);
        UUID analysisId = id(postPdf(browser, pdf(VALID_PDF, MediaType.APPLICATION_PDF_VALUE))
                .andExpect(status().isAccepted()).andReturn());
        pdfDocumentRepository.deleteAll();

        assertThat(worker.processOneSynchronously()).isTrue();

        Analysis failed = analysisRepository.findById(analysisId).orElseThrow();
        assertThat(failed.getStatus()).isEqualTo(AnalysisStatus.FAILED);
        assertThat(failed.getFailureCode()).isEqualTo("PDF_DOCUMENT_UNAVAILABLE");
        getPdf(browser, analysisId)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.failure.code").value("ANALYSIS_DOCUMENT_UNAVAILABLE"));
        verify(provider, never()).generate(any());
        assertThat(invocationRepository.count()).isZero();
    }

    @Test
    void retentionDeletesOnlyTerminalPdfAfterConfiguredWindow() throws Exception {
        UUID terminalId = id(postPdf(browser(true), pdf(VALID_PDF, MediaType.APPLICATION_PDF_VALUE))
                .andExpect(status().isAccepted()).andReturn());
        UUID activeId = id(postPdf(browser(true), pdf(VALID_PDF, MediaType.APPLICATION_PDF_VALUE))
                .andExpect(status().isAccepted()).andReturn());
        jdbcTemplate.update("""
                UPDATE "USR_IDENTIPAT_IA"."TT_ANALISIS"
                SET "VC_ESTADO" = 'COMPLETED', "DT_FECHA_COMPLETADO" = clock_timestamp() - interval '8 days',
                    "DT_ULTIMO_CAMBIO" = clock_timestamp() - interval '8 days',
                    "VC_USR_UPD" = ?, "DT_FECHA_UPD" = clock_timestamp(), "VC_HOST_UPD" = ?
                WHERE "UU_ID_ANALISIS" = ?
                """, fixtures().admin().actor(), fixtures().admin().host(), terminalId);
        jdbcTemplate.update("""
                UPDATE "USR_IDENTIPAT_IA"."TT_ANALISIS"
                SET "DT_ULTIMO_CAMBIO" = clock_timestamp() - interval '8 days',
                    "VC_USR_UPD" = ?, "DT_FECHA_UPD" = clock_timestamp(), "VC_HOST_UPD" = ?
                WHERE "UU_ID_ANALISIS" = ?
                """, fixtures().admin().actor(), fixtures().admin().host(), activeId);

        assertThat(pdfRetentionService.deleteExpiredTerminalDocuments()).isEqualTo(1);
        assertThat(pdfDocumentRepository.findById(terminalId)).isEmpty();
        assertThat(pdfDocumentRepository.findById(activeId)).isPresent();
    }

    @Test
    void newEffectivePeriodForSameHashRequiresReacceptanceBeforePdfPreprocessing() throws Exception {
        Browser browser = browser(true);
        UUID acceptanceA1 = acceptanceRepository.findAll().get(0).getAcceptanceId();
        fixtures().advanceLegalEffectivePeriodForScenario();

        postPdf(browser, pdf(VALID_PDF, MediaType.APPLICATION_PDF_VALUE))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("CONSENT_REQUIRED"));
        verify(preprocessingClient, never()).inspectPdf(any());
        verify(provider, never()).generate(any());

        acceptCurrent(browser);
        var document = legalDocumentRepository.findCurrent().orElseThrow();
        var acceptanceA2 = acceptanceRepository
                .findByUserIdAndAcceptedContentSha256AndAcceptedDocumentUpdatedAt(
                        browser.userId(), document.getContentSha256(), document.getUpdatedAt())
                .orElseThrow();
        MvcResult created = postPdf(browser, pdf(VALID_PDF, MediaType.APPLICATION_PDF_VALUE))
                .andExpect(status().isAccepted()).andReturn();
        Analysis analysis = analysisRepository.findById(id(created)).orElseThrow();
        assertThat(acceptanceA2.getAcceptanceId()).isNotEqualTo(acceptanceA1);
        assertThat(analysis.getTermsAcceptanceId()).isEqualTo(acceptanceA2.getAcceptanceId());
    }

    @Test
    void standardRequiresSessionConsentAndCsrfBeforePreprocessing() throws Exception {
        Browser accepted = browser(true);
        mockMvc.perform(multipart("/analyses/pdf")
                        .file(pdf(VALID_PDF, MediaType.APPLICATION_PDF_VALUE))
                        .cookie(accepted.session()))
                .andExpect(status().isForbidden());

        Browser withoutConsent = browser(false);
        postPdf(withoutConsent, pdf(VALID_PDF, MediaType.APPLICATION_PDF_VALUE))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("CONSENT_REQUIRED"));

        Csrf csrf = csrf();
        mockMvc.perform(multipart("/analyses/pdf")
                        .file(pdf(VALID_PDF, MediaType.APPLICATION_PDF_VALUE))
                        .cookie(csrf.cookie()).header("X-XSRF-TOKEN", csrf.token()))
                .andExpect(status().isUnauthorized());
        verify(preprocessingClient, never()).inspectPdf(any());
        verify(provider, never()).generate(any());
        assertThat(analysisRepository.count()).isZero();
    }

    @Test
    void adminUsesBearerWithoutCsrfAndInvalidBearerNeverFallsBack() throws Exception {
        User admin = user("ADMIN", "A");
        String token = jwtService.generateToken(admin.getDoi());

        MvcResult created = mockMvc.perform(multipart("/analyses/pdf")
                        .file(pdf(VALID_PDF, MediaType.APPLICATION_PDF_VALUE))
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + token))
                .andExpect(status().isAccepted())
                .andReturn();
        UUID analysisId = id(created);
        Analysis analysis = analysisRepository.findById(analysisId).orElseThrow();
        assertThat(analysis.getUserId()).isEqualTo(admin.getUserId());
        assertThat(analysis.getSessionId()).isNull();
        assertThat(analysis.getConsentEventId()).isNull();
        assertThat(analysis.getTermsAcceptanceId()).isNull();
        mockMvc.perform(get("/analyses/{analysisId}", analysisId)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.inputType").value("PDF"));

        Browser standard = browser(true);
        mockMvc.perform(multipart("/analyses/pdf")
                        .file(pdf(VALID_PDF, MediaType.APPLICATION_PDF_VALUE))
                        .header(HttpHeaders.AUTHORIZATION, "Bearer invalid-token")
                        .cookie(standard.session()))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("ADMIN_AUTHENTICATION_REQUIRED"));
        assertThat(analysisRepository.count()).isEqualTo(1);
    }

    @Test
    void validatesMimeSignatureAndSizeBeforePreprocessing() throws Exception {
        Browser browser = browser(true);
        postPdf(browser, pdf(VALID_PDF, MediaType.TEXT_PLAIN_VALUE))
                .andExpect(status().isUnsupportedMediaType())
                .andExpect(jsonPath("$.code").value("UNSUPPORTED_PDF_MEDIA_TYPE"));
        postPdf(browser, pdf("renamed".getBytes(StandardCharsets.US_ASCII),
                MediaType.APPLICATION_PDF_VALUE))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.code").value("INVALID_PDF"));
        postPdf(browser, pdf(("%PDF-" + "x".repeat(60)).getBytes(StandardCharsets.US_ASCII),
                MediaType.APPLICATION_PDF_VALUE))
                .andExpect(status().isPayloadTooLarge())
                .andExpect(jsonPath("$.code").value("PDF_TOO_LARGE"));
        verify(preprocessingClient, never()).inspectPdf(any());
        assertThat(analysisRepository.count()).isZero();
    }

    @ParameterizedTest
    @CsvSource({
            "INVALID_PDF,INVALID_PDF",
            "PDF_ENCRYPTED,PDF_ENCRYPTED_NOT_SUPPORTED",
            "PDF_PAGE_LIMIT_EXCEEDED,PDF_PAGE_LIMIT_EXCEEDED"
    })
    void mapsControlledPreprocessingErrorsAndDoesNotPersist(String internalCode, String publicCode)
            throws Exception {
        Browser browser = browser(true);
        when(preprocessingClient.inspectPdf(any(byte[].class)))
                .thenThrow(new PreprocessingPdfException(internalCode));

        postPdf(browser, pdf(VALID_PDF, MediaType.APPLICATION_PDF_VALUE))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.code").value(publicCode));
        assertThat(analysisRepository.count()).isZero();
    }

    @Test
    void validatesPageLimitButAcceptsPdfWithoutTextLayer() throws Exception {
        Browser browser = browser(true);
        when(preprocessingClient.inspectPdf(any(byte[].class))).thenReturn(inspection(true, 3));
        postPdf(browser, pdf(VALID_PDF, MediaType.APPLICATION_PDF_VALUE))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.code").value("PDF_PAGE_LIMIT_EXCEEDED"));

        when(preprocessingClient.inspectPdf(any(byte[].class))).thenReturn(inspection(false, 1));
        postPdf(browser, pdf(VALID_PDF, MediaType.APPLICATION_PDF_VALUE))
                .andExpect(status().isAccepted());
        assertThat(analysisRepository.count()).isEqualTo(1);
    }

    @Test
    void serviceOrAiUnavailableReturns503AndDoesNotPersist() throws Exception {
        Browser browser = browser(true);
        when(preprocessingClient.inspectPdf(any(byte[].class)))
                .thenThrow(new PreprocessingServiceUnavailableException("timeout"));
        postPdf(browser, pdf(VALID_PDF, MediaType.APPLICATION_PDF_VALUE))
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.code").value("PREPROCESSING_SERVICE_UNAVAILABLE"));

        when(preprocessingClient.inspectPdf(any(byte[].class))).thenReturn(inspection(true, 1));
        when(aiProperties.enabled()).thenReturn(false);
        postPdf(browser, pdf(VALID_PDF, MediaType.APPLICATION_PDF_VALUE))
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.code").value("ANALYSIS_AI_UNAVAILABLE"));
        assertThat(analysisRepository.count()).isZero();
    }

    private Browser browser(boolean acceptConsent) throws Exception {
        User user = user("STANDARD", "A");
        Csrf csrf = csrf();
        MvcResult sessionResult = mockMvc.perform(post("/standard-sessions")
                        .cookie(csrf.cookie()).header("X-XSRF-TOKEN", csrf.token())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"doi\":\"" + user.getDoi() + "\",\"doiType\":\"DNI\"}"))
                .andExpect(status().isCreated()).andReturn();
        Cookie sessionCookie = sessionResult.getResponse().getCookie("IDENTIPAT_STANDARD_SESSION");
        StandardSession session = sessionRepository.findAll().stream()
                .filter(value -> value.getUser().getUserId().equals(user.getUserId()))
                .findFirst().orElseThrow();
        if (acceptConsent) {
            mockMvc.perform(post("/standard-session/consent").cookie(sessionCookie, csrf.cookie())
                            .header("X-XSRF-TOKEN", csrf.token()).contentType(MediaType.APPLICATION_JSON)
                            .content("{\"contentHash\":\"" + fixtures().currentLegalHash()
                                    + "\",\"decision\":\"ACCEPTED\"}"))
                    .andExpect(status().isOk());
        }
        return new Browser(sessionCookie, csrf, session.getSessionId(), user.getUserId());
    }

    private void acceptCurrent(Browser browser) throws Exception {
        mockMvc.perform(post("/standard-session/consent")
                        .cookie(browser.session(), browser.csrf().cookie())
                        .header("X-XSRF-TOKEN", browser.csrf().token()).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"contentHash\":\"" + fixtures().currentLegalHash()
                                + "\",\"decision\":\"ACCEPTED\"}"))
                .andExpect(status().isOk());
    }

    private User user(String type, String status) {
        User user = new User();
        user.setDoi("F15-" + UUID.randomUUID());
        user.setDoiType("DNI");
        user.setUserType(type);
        user.setStatus(status);
        user.setPassword("unused-for-direct-jwt-test");
        return userRepository.saveAndFlush("STANDARD".equals(type)
                ? fixtures().registered(user) : fixtures().inserted(user));
    }

    private Csrf csrf() throws Exception {
        MvcResult result = mockMvc.perform(get("/standard-session/csrf"))
                .andExpect(status().isOk()).andReturn();
        return new Csrf(result.getResponse().getCookie("XSRF-TOKEN"), json(result).path("token").asText());
    }

    private org.springframework.test.web.servlet.ResultActions postPdf(Browser browser, MockMultipartFile file)
            throws Exception {
        return mockMvc.perform(multipart("/analyses/pdf").file(file)
                .cookie(browser.session(), browser.csrf().cookie())
                .header("X-XSRF-TOKEN", browser.csrf().token()));
    }

    private org.springframework.test.web.servlet.ResultActions postPdf(
            Browser browser, MockMultipartFile file, String idempotencyKey) throws Exception {
        return mockMvc.perform(multipart("/analyses/pdf").file(file)
                .cookie(browser.session(), browser.csrf().cookie())
                .header("X-XSRF-TOKEN", browser.csrf().token())
                .header("Idempotency-Key", idempotencyKey));
    }

    private org.springframework.test.web.servlet.ResultActions getPdf(Browser browser, UUID analysisId)
            throws Exception {
        return mockMvc.perform(get("/analyses/{analysisId}", analysisId).cookie(browser.session()));
    }

    private MockMultipartFile pdf(byte[] content, String mediaType) {
        return new MockMultipartFile("file", "sensitive-name.pdf", mediaType, content);
    }

    private PdfInspectionResponse inspection(boolean hasText, int pages) {
        return new PdfInspectionResponse(pages, hasText,
                hasText ? EXTRACTED_TEXT.codePointCount(0, EXTRACTED_TEXT.length()) : 0,
                hasText ? "TEXT_LAYER" : "NONE");
    }

    private UUID id(MvcResult result) throws Exception {
        return UUID.fromString(json(result).path("analysisId").asText());
    }

    private JsonNode json(MvcResult result) throws Exception {
        return objectMapper.readTree(result.getResponse().getContentAsString());
    }

    private String sha256(byte[] bytes) throws Exception {
        return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
    }

    private GenerativeAiResponse successResponse() throws Exception {
        JsonNode structured = objectMapper.readTree("""
                {
                  "schemaVersion":"analysis-result/3.0",
                  "summary":"La descripción presenta una posible solución tecnológica.",
                  "protectionOptions":[{
                    "type":"INVENTION_PATENT",
                    "applicability":"POSSIBLE",
                    "protectedSubjectMatter":"El mecanismo descrito",
                    "rationale":"La descripción plantea características técnicas.",
                    "legalBasis":[{"instrument":"DECISION_486","articles":["14"]}]
                  }],
                  "patentScreening":{
                    "applicable":true,
                    "article15":{"assessment":"NO_POTENTIAL_MATCH","rationale":"Sin coincidencias.","matches":[]},
                    "article20":{"assessment":"NO_POTENTIAL_MATCH","rationale":"Sin coincidencias.","matches":[]}
                  },
                  "geneticResourceAccess":{
                    "assessment":"NOT_INDICATED",
                    "rationale":"No se mencionan recursos genéticos.",
                    "missingInformation":[]
                  },
                  "traditionalKnowledgeAccess":{
                    "assessment":"NOT_INDICATED",
                    "rationale":"No se mencionan conocimientos colectivos indígenas.",
                    "missingInformation":[]
                  },
                  "observations":[],
                  "warnings":["No se realizó una búsqueda de antecedentes."]
                }
                """);
        return new GenerativeAiResponse(
                new ProviderExecution("fake", "fake-model", "response-pdf"),
                structured, objectMapper.readTree("{\"response\":\"raw\"}"),
                new TokenUsage(10L, 5L, 15L, objectMapper.createObjectNode()),
                "completed", 25L);
    }

    private record Csrf(Cookie cookie, String token) {
    }

    private record Browser(Cookie session, Csrf csrf, UUID sessionId, Long userId) {
    }
}
