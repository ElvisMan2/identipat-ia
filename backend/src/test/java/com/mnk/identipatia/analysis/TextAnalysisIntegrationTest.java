package com.mnk.identipatia.analysis;

import com.mnk.identipatia.provisioning.e.EIsolatedDatabase;
import com.mnk.identipatia.provisioning.e.EIntegralStopListener.FunctionalScenario;
import com.mnk.identipatia.provisioning.e.EV18Fixtures;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.junit.jupiter.api.AfterEach;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.mnk.identipatia.ai.GenerativeAiProvider;
import com.mnk.identipatia.ai.exception.GenerativeAiErrorType;
import com.mnk.identipatia.ai.exception.GenerativeAiException;
import com.mnk.identipatia.ai.model.GenerativeAiRequest;
import com.mnk.identipatia.ai.model.GenerativeAiResponse;
import com.mnk.identipatia.ai.model.ProviderExecution;
import com.mnk.identipatia.ai.model.TokenUsage;
import com.mnk.identipatia.analysis.model.AiInvocation;
import com.mnk.identipatia.analysis.model.AiInvocationStatus;
import com.mnk.identipatia.analysis.model.Analysis;
import com.mnk.identipatia.analysis.model.AnalysisStatus;
import com.mnk.identipatia.analysis.model.StoredAnalysisResult;
import com.mnk.identipatia.analysis.repository.AiInvocationRepository;
import com.mnk.identipatia.analysis.repository.AnalysisInputRepository;
import com.mnk.identipatia.analysis.repository.AnalysisRepository;
import com.mnk.identipatia.analysis.repository.StoredAnalysisResultRepository;
import com.mnk.identipatia.analysis.worker.AnalysisAttemptService;
import com.mnk.identipatia.analysis.worker.AnalysisClaimService;
import com.mnk.identipatia.analysis.worker.AnalysisWorker;
import com.mnk.identipatia.model.StandardSession;
import com.mnk.identipatia.model.User;
import com.mnk.identipatia.legal.repository.LegalDocumentHistoryRepository;
import com.mnk.identipatia.legal.repository.LegalDocumentRepository;
import com.mnk.identipatia.legal.repository.UserTermsAcceptanceRepository;
import com.mnk.identipatia.repository.ConsentEventRepository;
import com.mnk.identipatia.repository.StandardSessionRepository;
import com.mnk.identipatia.repository.UserRepository;
import com.mnk.identipatia.service.JwtService;
import com.mnk.identipatia.reporting.repository.AnalysisReportContextRepository;
import com.mnk.identipatia.reporting.service.AnalysisReportContextService;
import com.mnk.identipatia.reporting.service.DiagnosticReportPdfRenderer;
import jakarta.servlet.http.Cookie;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.boot.test.mock.mockito.SpyBean;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.reset;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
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
        "app.analysis.retry-delay=1ms",
        "app.analysis.lease-duration=30s"
})
@AutoConfigureMockMvc
@ActiveProfiles("test")
@org.junit.jupiter.api.parallel.ResourceLock("IDENTIPAT_E_PORT")
@org.junit.jupiter.api.parallel.Execution(org.junit.jupiter.api.parallel.ExecutionMode.SAME_THREAD)
@org.springframework.test.annotation.DirtiesContext(classMode = org.springframework.test.annotation.DirtiesContext.ClassMode.AFTER_EACH_TEST_METHOD)
class TextAnalysisIntegrationTest {

    private static EIsolatedDatabase database;
    private static final java.util.concurrent.atomic.AtomicInteger SCENARIO =
            new java.util.concurrent.atomic.AtomicInteger(Integer.getInteger("identipat.e.text.scenarioOffset", 0));

    @DynamicPropertySource
    static void provision(DynamicPropertyRegistry registry) throws Exception {
        database = EIsolatedDatabase.open("text_analysis_" + SCENARIO.incrementAndGet());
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
    @Autowired AiInvocationRepository invocationRepository;
    @Autowired StoredAnalysisResultRepository resultRepository;
    @Autowired AnalysisReportContextRepository reportContextRepository;
    @Autowired AnalysisWorker worker;
    @Autowired AnalysisClaimService claimService;
    @Autowired AnalysisAttemptService attemptService;
    @Autowired @Qualifier("analysisWorkerId") String workerId;
    @Autowired JwtService jwtService;
    @Autowired JdbcTemplate jdbcTemplate;

    @MockBean GenerativeAiProvider provider;
    @SpyBean AnalysisReportContextService reportContextService;
    @SpyBean DiagnosticReportPdfRenderer pdfRenderer;

    @BeforeEach
    void resetState() {
        reset(provider);
        when(provider.providerId()).thenReturn("fake");
    }

    @Test
    void idempotencyReplayReturnsSameAcceptedResponseAndConflictsOnChangedPayload() throws Exception {
        Browser browser = acceptedBrowser();
        String key = UUID.randomUUID().toString();
        String description = "Descripción técnica suficientemente extensa para replay HTTP.";

        MvcResult first = postAnalysis(browser, description, key)
                .andExpect(status().isAccepted())
                .andExpect(header().string(HttpHeaders.RETRY_AFTER, "2"))
                .andReturn();
        MvcResult replay = postAnalysis(browser, description, key)
                .andExpect(status().isAccepted())
                .andExpect(header().string(HttpHeaders.LOCATION,
                        "/analyses/" + id(first)))
                .andReturn();

        assertThat(json(replay)).isEqualTo(json(first));
        assertThat(analysisRepository.count()).isEqualTo(1);
        assertThat(inputRepository.count()).isEqualTo(1);
        assertThat(jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM \"USR_IDENTIPAT_IA\".\"TE_IDEMPOTENCIA_ANALISIS\" WHERE \"VC_ESTADO\" = 'ACCEPTED'",
                Integer.class)).isEqualTo(1);

        postAnalysis(browser,
                "Descripción distinta suficientemente extensa para provocar conflicto.", key)
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("IDEMPOTENCY_KEY_CONFLICT"));
        assertThat(analysisRepository.count()).isEqualTo(1);
    }

    @Test
    void malformedIdempotencyKeyFailsBeforeCreatingAnalysis() throws Exception {
        Browser browser = acceptedBrowser();

        postAnalysis(browser, "Descripción suficientemente extensa para validar la clave.", "invalid")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("INVALID_IDEMPOTENCY_KEY"));

        assertThat(analysisRepository.count()).isZero();
        assertThat(jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM \"USR_IDENTIPAT_IA\".\"TE_IDEMPOTENCIA_ANALISIS\"", Integer.class)).isZero();
    }

    @Test
    void completeHttpFlowIsAsyncDurableAndDoesNotExposeInvocationMetadata() throws Exception {
        Browser browser = acceptedBrowser();
        String original = "  Mecanismo ele\u0301ctrico\r\nmodular para controlar riego automáticamente.  ";

        MvcResult post = postAnalysis(browser, original)
                .andExpect(status().isAccepted())
                .andExpect(header().string(HttpHeaders.RETRY_AFTER, "2"))
                .andExpect(header().string(HttpHeaders.LOCATION,
                        org.hamcrest.Matchers.matchesPattern("/analyses/[0-9a-f-]+")))
                .andExpect(jsonPath("$.status").value("RECEIVED"))
                .andReturn();
        UUID analysisId = UUID.fromString(json(post).path("analysisId").asText());

        verify(provider, never()).generate(any());
        Analysis received = analysisRepository.findById(analysisId).orElseThrow();
        assertThat(received.getStatus()).isEqualTo(AnalysisStatus.RECEIVED);
        assertThat(received.getConsentEventId()).isNull();
        assertThat(received.getTermsAcceptanceId()).isNotNull();
        assertThat(inputRepository.findById(analysisId).orElseThrow())
                .satisfies(input -> {
                    assertThat(input.getOriginalText()).isEqualTo(original);
                    assertThat(input.getProcessedText())
                            .isEqualTo("Mecanismo eléctrico\nmodular para controlar riego automáticamente.");
                    assertThat(input.getSourceMetadata().isObject()).isTrue();
                    assertThat(input.getSourceMetadata()).isEmpty();
                    assertThat(input.getProcessedAt()).isNotNull();
                });

        getAnalysis(browser, analysisId)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("RECEIVED"))
                .andExpect(jsonPath("$.inputType").value("TEXT"))
                .andExpect(jsonPath("$.result").isEmpty())
                .andExpect(jsonPath("$.failure").isEmpty());

        when(provider.generate(any())).thenReturn(successResponse());
        assertThat(worker.processOneSynchronously()).isTrue();

        Analysis completed = analysisRepository.findById(analysisId).orElseThrow();
        assertThat(completed.getStatus()).isEqualTo(AnalysisStatus.COMPLETED);
        assertThat(reportContextRepository.findById(analysisId).orElseThrow().getReportVersion())
                .isEqualTo("diagnostic-report/1.1");
        assertThat(completed.getLeaseOwner()).isNull();
        assertThat(resultRepository.findById(analysisId)).isPresent();
        AiInvocation invocation = invocationRepository.findAllByAnalysisIdOrderByAttemptNumber(analysisId).getFirst();
        assertThat(invocation.getStatus()).isEqualTo(AiInvocationStatus.SUCCEEDED);
        assertThat(invocation.getAttemptNumber()).isEqualTo(1);
        assertThat(invocation.getPromptId()).isEqualTo("intellectual-property-analysis");
        assertThat(invocation.getPromptVersion()).isEqualTo("0.5.3");
        assertThat(invocation.getOutputSchemaId()).isEqualTo("analysis-result");
        assertThat(invocation.getOutputSchemaVersion()).isEqualTo("3.0");
        assertThat(invocation.getRenderedPromptSnapshot()).contains("Mecanismo eléctrico");
        assertThat(invocation.getTemplateHash()).matches("[0-9a-f]{64}");
        assertThat(invocation.getRenderedHash()).matches("[0-9a-f]{64}");
        assertThat(invocation.getRequestParameters().path("maxOutputTokens").asInt()).isEqualTo(6000);
        assertThat(invocation.getRawProviderResponse().path("response").asText()).isEqualTo("raw");
        assertThat(invocation.getTotalTokens()).isEqualTo(15);

        verify(provider).generate(any(GenerativeAiRequest.class));
        getAnalysis(browser, analysisId)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("COMPLETED"))
                .andExpect(jsonPath("$.result.schemaVersion").value("analysis-result/3.0"))
                .andExpect(jsonPath("$.result.patentabilityAssessment").doesNotExist())
                .andExpect(jsonPath("$.result.patentScreening.applicable").value(true))
                .andExpect(jsonPath("$.result.traditionalKnowledgeAccess.assessment")
                        .value("NOT_INDICATED"))
                .andExpect(jsonPath("$.result.protectionOptions[0].protectedSubjectMatter").exists())
                .andExpect(jsonPath("$.provider").doesNotExist())
                .andExpect(jsonPath("$.invocations").doesNotExist());

        mockMvc.perform(get("/analyses/{analysisId}/report", analysisId)
                        .cookie(browser.session(), browser.csrf().cookie())
                        .header("X-XSRF-TOKEN", browser.csrf().token())
                        .accept(MediaType.APPLICATION_JSON))
                .andExpect(status().isOk())
                .andExpect(header().string(HttpHeaders.CACHE_CONTROL, "no-store"))
                .andExpect(jsonPath("$.analysisId").value(analysisId.toString()))
                .andExpect(jsonPath("$.reportVersion").value("diagnostic-report/1.1"))
                .andExpect(jsonPath("$.disclaimer.version").value(database.manifest().disclaimer().version()))
                .andExpect(jsonPath("$.sessionId").doesNotExist())
                .andExpect(jsonPath("$.userId").doesNotExist());
        mockMvc.perform(get("/analyses/{analysisId}/report.pdf", analysisId)
                        .cookie(browser.session(), browser.csrf().cookie())
                        .header("X-XSRF-TOKEN", browser.csrf().token())
                        .accept(MediaType.APPLICATION_PDF))
                .andExpect(status().isOk())
                .andExpect(header().string(HttpHeaders.CONTENT_TYPE, MediaType.APPLICATION_PDF_VALUE))
                .andExpect(header().string("X-Content-Type-Options", "nosniff"))
                .andExpect(result -> assertThat(result.getResponse().getContentAsByteArray())
                        .startsWith('%', 'P', 'D', 'F', '-'));
        mockMvc.perform(get("/analyses/{analysisId}/guidance", analysisId)
                        .cookie(browser.session())
                        .accept(MediaType.APPLICATION_JSON))
                .andExpect(status().isOk())
                .andExpect(header().string(HttpHeaders.CACHE_CONTROL, "no-store"))
                .andExpect(jsonPath("$.guidanceVersion").value("analysis-guidance/1.0"))
                .andExpect(jsonPath("$.analysisId").value(analysisId.toString()))
                .andExpect(jsonPath("$.sessionId").doesNotExist())
                .andExpect(jsonPath("$.userId").doesNotExist());
        Browser other = acceptedBrowser();
        mockMvc.perform(get("/analyses/{analysisId}/report", analysisId).cookie(other.session()))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("ANALYSIS_NOT_FOUND"));
        mockMvc.perform(get("/analyses/{analysisId}/guidance", analysisId).cookie(other.session()))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("ANALYSIS_NOT_FOUND"));
        mockMvc.perform(get("/analyses/{analysisId}/report.pdf", analysisId)
                        .cookie(other.session(), other.csrf().cookie())
                        .header("X-XSRF-TOKEN", other.csrf().token())
                        .accept(MediaType.APPLICATION_PDF))
                .andExpect(status().isNotFound())
                .andExpect(header().string(HttpHeaders.CONTENT_TYPE, MediaType.APPLICATION_JSON_VALUE))
                .andExpect(jsonPath("$.code").value("ANALYSIS_NOT_FOUND"));
        mockMvc.perform(get("/analyses/{analysisId}/report.pdf", analysisId)
                        .accept(MediaType.APPLICATION_PDF))
                .andExpect(status().isUnauthorized())
                .andExpect(header().string(HttpHeaders.CONTENT_TYPE, MediaType.APPLICATION_JSON_VALUE))
                .andExpect(jsonPath("$.code").value("STANDARD_SESSION_REQUIRED"));
        mockMvc.perform(get("/analyses/{analysisId}/guidance", analysisId))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("STANDARD_SESSION_REQUIRED"));
        mockMvc.perform(get("/analyses/{analysisId}/report.pdf", analysisId)
                        .cookie(browser.session(), browser.csrf().cookie())
                        .header("X-XSRF-TOKEN", browser.csrf().token())
                        .header(HttpHeaders.AUTHORIZATION, "Bearer manipulated-token")
                        .accept(MediaType.APPLICATION_PDF))
                .andExpect(status().isUnauthorized())
                .andExpect(header().string(HttpHeaders.CONTENT_TYPE, MediaType.APPLICATION_JSON_VALUE))
                .andExpect(jsonPath("$.code").value("ADMIN_AUTHENTICATION_REQUIRED"));
        mockMvc.perform(get("/analyses/{analysisId}/guidance", analysisId)
                        .cookie(browser.session())
                        .header(HttpHeaders.AUTHORIZATION, "Bearer manipulated-token"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("ADMIN_AUTHENTICATION_REQUIRED"));
    }

    @Test
    void newEffectivePeriodForSameHashRequiresReacceptanceBeforeTextAnalysis() throws Exception {
        Browser browser = acceptedBrowser();
        UUID acceptanceA1 = acceptanceRepository.findAll().get(0).getAcceptanceId();
        fixtures().advanceLegalEffectivePeriodForScenario();

        postAnalysis(browser, "Descripción suficientemente extensa para comprobar la nueva vigencia.")
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("CONSENT_REQUIRED"));
        verify(provider, never()).generate(any());

        acceptCurrent(browser);
        var document = legalDocumentRepository.findCurrent().orElseThrow();
        var acceptanceA2 = acceptanceRepository
                .findByUserIdAndAcceptedContentSha256AndAcceptedDocumentUpdatedAt(
                        browser.userId(), document.getContentSha256(), document.getUpdatedAt())
                .orElseThrow();
        MvcResult created = postAnalysis(browser,
                "Descripción suficientemente extensa para comprobar la reaceptación.")
                .andExpect(status().isAccepted()).andReturn();
        Analysis analysis = analysisRepository.findById(id(created)).orElseThrow();
        assertThat(acceptanceA2.getAcceptanceId()).isNotEqualTo(acceptanceA1);
        assertThat(analysis.getTermsAcceptanceId()).isEqualTo(acceptanceA2.getAcceptanceId());
    }

    @Test
    @FunctionalScenario
    void unexpectedPdfRendererFailureReturnsControlledJsonErrorForStandardSession() throws Exception {
        Browser browser = acceptedBrowser();
        UUID analysisId = id(postAnalysis(browser,
                "Descripción técnica suficientemente extensa para probar un fallo controlado del PDF.")
                .andExpect(status().isAccepted()).andReturn());
        when(provider.generate(any())).thenReturn(successResponse());
        assertThat(worker.processOneSynchronously()).isTrue();
        doThrow(new IllegalStateException("synthetic renderer failure"))
                .when(pdfRenderer).render(any());

        mockMvc.perform(get("/analyses/{analysisId}/report.pdf", analysisId)
                        .cookie(browser.session(), browser.csrf().cookie())
                        .header("X-XSRF-TOKEN", browser.csrf().token())
                        .accept(MediaType.APPLICATION_PDF))
                .andExpect(status().isInternalServerError())
                .andExpect(header().string(HttpHeaders.CONTENT_TYPE, MediaType.APPLICATION_JSON_VALUE))
                .andExpect(jsonPath("$.code").value("REPORT_GENERATION_FAILED"));
    }

    @Test
    void adminBearerCreatesReadsAndWorkerCompletesAnalysisWithoutStandardContext() throws Exception {
        User admin = user("ADMIN", "A");
        String token = jwtService.generateToken(admin.getDoi());

        MvcResult created = postAdminAnalysis(token,
                "Descripción administrativa suficientemente extensa para analizar sin sesión.")
                .andExpect(status().isAccepted())
                .andExpect(jsonPath("$.status").value("RECEIVED"))
                .andReturn();
        UUID analysisId = id(created);

        Analysis analysis = analysisRepository.findById(analysisId).orElseThrow();
        assertThat(analysis.getUserId()).isEqualTo(admin.getUserId());
        assertThat(analysis.getSessionId()).isNull();
        assertThat(analysis.getConsentEventId()).isNull();
        assertThat(analysis.getTermsAcceptanceId()).isNull();
        assertThat(sessionRepository.count()).isZero();
        assertThat(consentRepository.count()).isZero();

        getAdminAnalysis(token, analysisId)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("RECEIVED"));

        when(provider.generate(any())).thenReturn(successResponse());
        assertThat(worker.processOneSynchronously()).isTrue();
        assertThat(analysisRepository.findById(analysisId).orElseThrow().getStatus())
                .isEqualTo(AnalysisStatus.COMPLETED);
        getAdminAnalysis(token, analysisId)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("COMPLETED"));
    }

    @Test
    void adminJwtReplayIsAcceptedAndIdempotencyIsIsolatedBetweenAdministrators() throws Exception {
        User firstAdmin = user("ADMIN", "A");
        User secondAdmin = user("ADMIN", "A");
        String firstToken = jwtService.generateToken(firstAdmin.getDoi());
        String secondToken = jwtService.generateToken(secondAdmin.getDoi());
        String key = UUID.randomUUID().toString();
        String description = "Descripción ADMIN suficientemente extensa para validar replay e aislamiento.";

        MvcResult first = postAdminAnalysis(firstToken, description, key)
                .andExpect(status().isAccepted())
                .andReturn();
        MvcResult replay = postAdminAnalysis(firstToken, description, key)
                .andExpect(status().isAccepted())
                .andReturn();
        MvcResult isolated = postAdminAnalysis(secondToken, description, key)
                .andExpect(status().isAccepted())
                .andReturn();

        assertThat(id(replay)).isEqualTo(id(first));
        assertThat(id(isolated)).isNotEqualTo(id(first));
        assertThat(analysisRepository.count()).isEqualTo(2);
        assertThat(jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM \"USR_IDENTIPAT_IA\".\"TE_IDEMPOTENCIA_ANALISIS\" WHERE \"VC_ESTADO\" = 'ACCEPTED'",
                Integer.class)).isEqualTo(2);
    }

    @Test
    void analysisOwnershipIsIsolatedAcrossAdminAndStandardContexts() throws Exception {
        User owner = user("ADMIN", "A");
        User other = user("ADMIN", "A");
        String ownerToken = jwtService.generateToken(owner.getDoi());
        String otherToken = jwtService.generateToken(other.getDoi());
        UUID adminAnalysisId = id(postAdminAnalysis(ownerToken,
                "Descripción administrativa suficientemente extensa para validar aislamiento.")
                .andExpect(status().isAccepted()).andReturn());

        getAdminAnalysis(otherToken, adminAnalysisId)
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("ANALYSIS_NOT_FOUND"));
        Browser standard = acceptedBrowser();
        getAnalysis(standard, adminAnalysisId)
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("ANALYSIS_NOT_FOUND"));

        UUID standardAnalysisId = id(postAnalysis(standard,
                "Descripción STANDARD suficientemente extensa para validar aislamiento.")
                .andExpect(status().isAccepted()).andReturn());
        getAdminAnalysis(ownerToken, standardAnalysisId)
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("ANALYSIS_NOT_FOUND"));
    }

    @Test
    void validAdminBearerTakesPrecedenceOverStandardCookieAndNeedsNoCsrf() throws Exception {
        Browser standard = acceptedBrowser();
        User admin = user("ADMIN", "A");
        String token = jwtService.generateToken(admin.getDoi());

        MvcResult created = mockMvc.perform(post("/analyses/text")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + token)
                        .cookie(standard.session())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"description\":\"Descripción administrativa con cookie ajena presente.\"}"))
                .andExpect(status().isAccepted()).andReturn();

        Analysis analysis = analysisRepository.findById(id(created)).orElseThrow();
        assertThat(analysis.getUserId()).isEqualTo(admin.getUserId());
        assertThat(analysis.getSessionId()).isNull();
        assertThat(analysis.getConsentEventId()).isNull();
        assertThat(analysis.getTermsAcceptanceId()).isNull();
    }

    @Test
    void invalidBearerNeverFallsBackToValidStandardCookie() throws Exception {
        Browser standard = acceptedBrowser();

        mockMvc.perform(post("/analyses/text")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer invalid-token")
                        .cookie(standard.session())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"description\":\"Descripción suficientemente extensa para no autorizar.\"}"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("ADMIN_AUTHENTICATION_REQUIRED"));
        assertThat(analysisRepository.count()).isZero();
    }

    @Test
    void missingInactiveOrNonAdminBearerCannotCreateAnalysis() throws Exception {
        Csrf csrf = csrf();
        mockMvc.perform(post("/analyses/text").cookie(csrf.cookie())
                        .header("X-XSRF-TOKEN", csrf.token()).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"description\":\"Descripción suficientemente extensa sin credenciales.\"}"))
                .andExpect(status().isUnauthorized());

        User inactive = user("ADMIN", "I");
        postAdminAnalysis(jwtService.generateToken(inactive.getDoi()),
                "Descripción suficientemente extensa para ADMIN inactivo.")
                .andExpect(status().isUnauthorized());

        User standard = user("STANDARD", "A");
        postAdminAnalysis(jwtService.generateToken(standard.getDoi()),
                "Descripción suficientemente extensa para token no ADMIN.")
                .andExpect(status().isUnauthorized());
        assertThat(analysisRepository.count()).isZero();
    }

    @Test
    void databaseEnforcesCompleteOrAbsentAccessContextAndKeepsStandardForeignKeys() throws Exception {
        User admin = user("ADMIN", "A");
        UUID bothNull = UUID.randomUUID();
        jdbcTemplate.update("""
                INSERT INTO "USR_IDENTIPAT_IA"."TT_ANALISIS"
                    ("UU_ID_ANALISIS", "NU_ID_USUARIO", "UU_ID_SESION", "UU_ID_EVENTO_CONSENTIMIENTO", "VC_TIPO_ENTRADA", "VC_ESTADO", "DT_FECHA_INS", "DT_ULTIMO_CAMBIO", "VC_USR_INS", "VC_HOST_INS")
                VALUES (?, ?, NULL, NULL, 'TEXT', 'RECEIVED', now(), now(), ?, ?)
                """, bothNull, admin.getUserId(), fixtures().admin().actor(), fixtures().admin().host());
        assertThat(analysisRepository.findById(bothNull)).isPresent();

        assertThatThrownBy(() -> jdbcTemplate.update("""
                INSERT INTO "USR_IDENTIPAT_IA"."TT_ANALISIS"
                    ("UU_ID_ANALISIS", "NU_ID_USUARIO", "UU_ID_SESION", "UU_ID_EVENTO_CONSENTIMIENTO", "VC_TIPO_ENTRADA", "VC_ESTADO", "DT_FECHA_INS", "DT_ULTIMO_CAMBIO", "VC_USR_INS", "VC_HOST_INS")
                VALUES (?, ?, ?, NULL, 'TEXT', 'RECEIVED', now(), now(), ?, ?)
                """, UUID.randomUUID(), admin.getUserId(), UUID.randomUUID(),
                fixtures().admin().actor(), fixtures().admin().host()))
                .isInstanceOf(DataIntegrityViolationException.class);
        assertThatThrownBy(() -> jdbcTemplate.update("""
                INSERT INTO "USR_IDENTIPAT_IA"."TT_ANALISIS"
                    ("UU_ID_ANALISIS", "NU_ID_USUARIO", "UU_ID_SESION", "UU_ID_EVENTO_CONSENTIMIENTO", "VC_TIPO_ENTRADA", "VC_ESTADO", "DT_FECHA_INS", "DT_ULTIMO_CAMBIO", "VC_USR_INS", "VC_HOST_INS")
                VALUES (?, ?, NULL, ?, 'TEXT', 'RECEIVED', now(), now(), ?, ?)
                """, UUID.randomUUID(), admin.getUserId(), UUID.randomUUID(),
                fixtures().admin().actor(), fixtures().admin().host()))
                .isInstanceOf(DataIntegrityViolationException.class);
        assertThatThrownBy(() -> jdbcTemplate.update("""
                INSERT INTO "USR_IDENTIPAT_IA"."TT_ANALISIS"
                    ("UU_ID_ANALISIS", "NU_ID_USUARIO", "UU_ID_SESION", "UU_ID_EVENTO_CONSENTIMIENTO", "VC_TIPO_ENTRADA", "VC_ESTADO", "DT_FECHA_INS", "DT_ULTIMO_CAMBIO", "VC_USR_INS", "VC_HOST_INS")
                VALUES (?, ?, ?, ?, 'TEXT', 'RECEIVED', now(), now(), ?, ?)
                """, UUID.randomUUID(), admin.getUserId(), UUID.randomUUID(), UUID.randomUUID(),
                fixtures().admin().actor(), fixtures().admin().host()))
                .isInstanceOf(DataIntegrityViolationException.class);

        Browser standard = acceptedBrowser();
        UUID standardId = id(postAnalysis(standard,
                "Descripción suficientemente extensa para probar contexto STANDARD completo.")
                .andExpect(status().isAccepted()).andReturn());
        Analysis standardAnalysis = analysisRepository.findById(standardId).orElseThrow();
        assertThat(standardAnalysis.getSessionId()).isNotNull();
        assertThat(standardAnalysis.getConsentEventId()).isNull();
        assertThat(standardAnalysis.getTermsAcceptanceId()).isNotNull();
    }

    @Test
    void postRequiresSessionCsrfConsentAndConfiguredLength() throws Exception {
        Csrf csrf = csrf();
        mockMvc.perform(post("/analyses/text").cookie(csrf.cookie())
                        .header("X-XSRF-TOKEN", csrf.token()).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"description\":\"Descripción suficientemente extensa\"}"))
                .andExpect(status().isUnauthorized());

        Browser withoutConsent = browser(false);
        postAnalysis(withoutConsent, "Descripción suficientemente extensa para analizar.")
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("CONSENT_REQUIRED"));
        mockMvc.perform(post("/analyses/text").cookie(withoutConsent.session())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"description\":\"Descripción suficientemente extensa para analizar.\"}"))
                .andExpect(status().isForbidden());
        postAnalysis(withoutConsent, " corto ")
                .andExpect(status().isConflict());
        verify(provider, never()).generate(any());

        Browser accepted = acceptedBrowser();
        postAnalysis(accepted, " corto ")
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.code").value("INVALID_ANALYSIS_DESCRIPTION"));
        postAnalysis(accepted, "x".repeat(20_001))
                .andExpect(status().isUnprocessableEntity());
        mockMvc.perform(post("/analyses/text").cookie(accepted.session(), accepted.csrf().cookie())
                        .header("X-XSRF-TOKEN", accepted.csrf().token())
                        .contentType(MediaType.APPLICATION_JSON).content("{"))
                .andExpect(status().isBadRequest());
    }

    @Test
    void getUsesCurrentSessionOnlyNeedsNoCsrfAndExpiredSessionIsUnauthorized() throws Exception {
        Browser owner = acceptedBrowser();
        UUID analysisId = id(postAnalysis(owner, "Descripción técnica suficientemente extensa para consulta.")
                .andExpect(status().isAccepted()).andReturn());
        Browser other = acceptedBrowser();

        getAnalysis(other, analysisId)
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("ANALYSIS_NOT_FOUND"));
        getAnalysis(owner, UUID.randomUUID()).andExpect(status().isNotFound());
        getAnalysis(owner, analysisId).andExpect(status().isOk());

        StandardSession session = sessionRepository.findById(owner.sessionId()).orElseThrow();
        session.setExpiresAt(session.getCreatedAt().plusMillis(1));
        sessionRepository.saveAndFlush(fixtures().updated(session));
        getAnalysis(owner, analysisId).andExpect(status().isUnauthorized());
    }

    @Test
    @FunctionalScenario
    void getPreservesHistoricalV10ResultWithoutReinterpretingIt() throws Exception {
        Browser browser = acceptedBrowser();
        UUID analysisId = id(postAnalysis(browser,
                "Descripción técnica suficientemente extensa para resultado histórico.").andReturn());
        Instant completedAt = Instant.now();
        Analysis analysis = analysisRepository.findById(analysisId).orElseThrow();
        analysis.setStatus(AnalysisStatus.COMPLETED);
        analysis.setCompletedAt(completedAt);
        analysis.setUpdatedAt(completedAt);
        analysisRepository.saveAndFlush(fixtures().updated(analysis));

        StoredAnalysisResult historical = new StoredAnalysisResult();
        historical.setAnalysisId(analysisId);
        historical.setSchemaVersion("analysis-result/1.0");
        historical.setResultJson(objectMapper.readTree("""
                {
                  "schemaVersion":"analysis-result/1.0",
                  "summary":"Resultado histórico",
                  "patentabilityAssessment":{"outcome":"INSUFFICIENT_INFORMATION","rationale":"Faltan datos."},
                  "protectionOptions":[],
                  "observations":[],
                  "warnings":[]
                }
                """));
        historical.setCreatedAt(completedAt);
        resultRepository.saveAndFlush(fixtures().processed(historical));

        getAnalysis(browser, analysisId)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.result.schemaVersion").value("analysis-result/1.0"))
                .andExpect(jsonPath("$.result.patentabilityAssessment.outcome")
                        .value("INSUFFICIENT_INFORMATION"))
                .andExpect(jsonPath("$.result.patentScreening").doesNotExist());
    }

    @Test
    void retryableTimeoutSchedulesRetryThenSecondAttemptCompletes() throws Exception {
        Browser browser = acceptedBrowser();
        UUID analysisId = id(postAnalysis(browser, "Mecanismo técnico con descripción suficiente para reintentar.")
                .andReturn());
        when(provider.generate(any()))
                .thenThrow(timeout(true))
                .thenReturn(successResponse());

        assertThat(worker.processOneSynchronously()).isTrue();
        Analysis retrying = analysisRepository.findById(analysisId).orElseThrow();
        assertThat(retrying.getStatus()).isEqualTo(AnalysisStatus.ANALYZING);
        assertThat(retrying.getNextAttemptAt()).isNotNull();
        assertThat(retrying.getLeaseOwner()).isNull();
        assertThat(invocationRepository.findAllByAnalysisIdOrderByAttemptNumber(analysisId).getFirst().getStatus())
                .isEqualTo(AiInvocationStatus.TIMED_OUT);

        Thread.sleep(5);
        assertThat(worker.processOneSynchronously()).isTrue();
        assertThat(analysisRepository.findById(analysisId).orElseThrow().getStatus())
                .isEqualTo(AnalysisStatus.COMPLETED);
        assertThat(invocationRepository.findAllByAnalysisIdOrderByAttemptNumber(analysisId))
                .extracting(AiInvocation::getAttemptNumber).containsExactly(1, 2);
    }

    @Test
    void contentBlockFailsOnceAndPublishesNeutralFailure() throws Exception {
        Browser browser = acceptedBrowser();
        UUID analysisId = id(postAnalysis(browser, "Descripción técnica suficiente con dato centinela PRIVADO.")
                .andReturn());
        when(provider.generate(any())).thenThrow(contentBlocked("SAFETY", true));

        assertThat(worker.processOneSynchronously()).isTrue();
        assertThat(worker.processOneSynchronously()).isFalse();
        Analysis analysis = analysisRepository.findById(analysisId).orElseThrow();
        assertThat(analysis.getStatus()).isEqualTo(AnalysisStatus.FAILED);
        assertThat(analysis.getFailureCode()).isEqualTo("AI_CONTENT_BLOCKED");
        assertThat(analysis.getNextAttemptAt()).isNull();
        AiInvocation invocation = invocationRepository.findAllByAnalysisIdOrderByAttemptNumber(analysisId).getFirst();
        assertThat(invocation.getStatus()).isEqualTo(AiInvocationStatus.FAILED);
        assertThat(invocation.getErrorCode()).isEqualTo("AI_CONTENT_BLOCKED");
        assertThat(invocation.getRetryable()).isFalse();
        assertThat(invocation.getFinishReason()).isEqualTo("SAFETY");
        getAnalysis(browser, analysisId)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.failure.code").value("ANALYSIS_CONTENT_RESTRICTED"))
                .andExpect(jsonPath("$.failure.message").value(
                        "No fue posible completar el análisis porque el servicio de inteligencia artificial restringió el procesamiento de esta solicitud. Puedes revisar su contenido o consultar los canales oficiales de orientación."))
                .andExpect(jsonPath("$.result").isEmpty());
        assertThat(invocation.getErrorMessage()).doesNotContain("PRIVADO", "secret", "raw response");
    }

    @Test
    void retryableFailureFollowedByContentBlockEndsWithoutFurtherRetry() throws Exception {
        Browser browser = acceptedBrowser();
        UUID analysisId = id(postAnalysis(browser, "Descripción técnica suficiente para dos intentos.")
                .andReturn());
        when(provider.generate(any())).thenThrow(timeout(true)).thenThrow(contentBlocked(null));

        assertThat(worker.processOneSynchronously()).isTrue();
        Thread.sleep(5);
        assertThat(worker.processOneSynchronously()).isTrue();
        assertThat(worker.processOneSynchronously()).isFalse();
        List<AiInvocation> invocations = invocationRepository.findAllByAnalysisIdOrderByAttemptNumber(analysisId);
        assertThat(invocations).hasSize(2);
        assertThat(invocations.get(0).getRetryable()).isTrue();
        assertThat(invocations.get(1).getRetryable()).isFalse();
        assertThat(invocations.get(1).getFinishReason()).isNull();
        assertThat(analysisRepository.findById(analysisId).orElseThrow().getFailureCode())
                .isEqualTo("AI_CONTENT_BLOCKED");
    }

    @Test
    void secondRetryableFailureIsTerminalAndPublicFailureIsSanitized() throws Exception {
        Browser browser = acceptedBrowser();
        UUID analysisId = id(postAnalysis(browser, "Mecanismo técnico con descripción suficiente para fallar.")
                .andReturn());
        when(provider.generate(any())).thenThrow(timeout(true));

        assertThat(worker.processOneSynchronously()).isTrue();
        Thread.sleep(5);
        assertThat(worker.processOneSynchronously()).isTrue();
        assertThat(worker.processOneSynchronously()).isFalse();
        assertThat(invocationRepository.findAllByAnalysisIdOrderByAttemptNumber(analysisId)).hasSize(2);
        getAnalysis(browser, analysisId)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("FAILED"))
                .andExpect(jsonPath("$.failure.code").value("ANALYSIS_TEMPORARILY_UNAVAILABLE"))
                .andExpect(jsonPath("$.failure.message")
                        .value("No fue posible completar el análisis en este momento."))
                .andExpect(jsonPath("$.result").isEmpty());
    }

    @Test
    @FunctionalScenario
    void expiredLeaseAbandonsStartedAttemptButActiveLeaseDoesNot() throws Exception {
        Browser browser = acceptedBrowser();
        UUID analysisId = id(postAnalysis(browser, "Descripción técnica extensa para recuperar un worker caído.")
                .andReturn());
        assertThat(claimService.claimNext("crashed-worker")).contains(analysisId);
        assertThat(attemptService.prepare(analysisId, "crashed-worker", provider)).isPresent();
        getAnalysis(browser, analysisId)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("ANALYZING"));
        assertThat(worker.processOneSynchronously()).isFalse();
        assertThat(invocationRepository.findAllByAnalysisIdOrderByAttemptNumber(analysisId).getFirst().getStatus())
                .isEqualTo(AiInvocationStatus.STARTED);

        Analysis stale = analysisRepository.findById(analysisId).orElseThrow();
        stale.setLeaseUntil(Instant.now().minusSeconds(1));
        analysisRepository.saveAndFlush(fixtures().updated(stale));
        when(provider.generate(any())).thenReturn(successResponse());

        assertThat(worker.processOneSynchronously()).isTrue();
        List<AiInvocation> attempts = invocationRepository.findAllByAnalysisIdOrderByAttemptNumber(analysisId);
        assertThat(attempts).hasSize(2);
        assertThat(attempts.get(0).getStatus()).isEqualTo(AiInvocationStatus.ABANDONED);
        assertThat(attempts.get(0).getErrorCode()).isEqualTo("WORKER_LEASE_LOST");
        assertThat(attempts.get(1).getStatus()).isEqualTo(AiInvocationStatus.SUCCEEDED);
    }

    @Test
    void concurrentClaimsUseSkipLockedAndOnlyOneWorkerWins() throws Exception {
        Browser browser = acceptedBrowser();
        UUID analysisId = id(postAnalysis(browser, "Descripción técnica extensa para probar claim concurrente.")
                .andReturn());
        CountDownLatch start = new CountDownLatch(1);
        try (var pool = Executors.newFixedThreadPool(2)) {
            Future<Optional<UUID>> first = pool.submit(() -> {
                start.await();
                return claimService.claimNext("worker-a");
            });
            Future<Optional<UUID>> second = pool.submit(() -> {
                start.await();
                return claimService.claimNext("worker-b");
            });
            start.countDown();
            assertThat(List.of(first.get(), second.get()).stream().filter(Optional::isPresent).toList())
                    .containsExactly(Optional.of(analysisId));
        }
        Analysis claimed = analysisRepository.findById(analysisId).orElseThrow();
        Instant startedAt = claimed.getStartedAt();
        assertThat(claimed.getLeaseOwner()).isIn("worker-a", "worker-b");
        claimed.setLeaseUntil(Instant.now().minusSeconds(1));
        analysisRepository.saveAndFlush(fixtures().updated(claimed));
        assertThat(claimService.claimNext("worker-c")).contains(analysisId);
        assertThat(analysisRepository.findById(analysisId).orElseThrow().getStartedAt()).isEqualTo(startedAt);
    }

    @Test
    void failedSuccessTransactionCannotLeaveCompletedWithoutResult() throws Exception {
        Browser browser = acceptedBrowser();
        UUID analysisId = id(postAnalysis(browser,
                "Descripción técnica extensa para verificar atomicidad transaccional.").andReturn());
        assertThat(claimService.claimNext("atomic-worker")).contains(analysisId);
        AnalysisAttemptService.AttemptContext attempt =
                attemptService.prepare(analysisId, "atomic-worker", provider).orElseThrow();
        GenerativeAiResponse valid = successResponse();
        GenerativeAiResponse oversizedColumn = new GenerativeAiResponse(
                valid.provider(), valid.structuredOutput(), valid.rawProviderResponse(), valid.tokenUsage(),
                "x".repeat(300), valid.latencyMs());
        var canonical = objectMapper.treeToValue(valid.structuredOutput(),
                com.mnk.identipatia.analysis.result.v3.AnalysisResultV3.class);

        assertThat(org.assertj.core.api.Assertions.catchThrowable(() ->
                attemptService.succeed(analysisId, attempt.invocationId(), "atomic-worker",
                        oversizedColumn, canonical)))
                .isInstanceOf(DataIntegrityViolationException.class);
        assertThat(analysisRepository.findById(analysisId).orElseThrow().getStatus())
                .isEqualTo(AnalysisStatus.ANALYZING);
        assertThat(resultRepository.findById(analysisId)).isEmpty();
        assertThat(invocationRepository.findById(attempt.invocationId()).orElseThrow().getStatus())
                .isEqualTo(AiInvocationStatus.STARTED);
    }

    @Test
    void reportContextFailureRollsBackResultAndCompletedTransition() throws Exception {
        Browser browser = acceptedBrowser();
        UUID analysisId = id(postAnalysis(browser,
                "Descripción técnica extensa para verificar atomicidad del contexto del reporte.").andReturn());
        assertThat(claimService.claimNext("context-worker")).contains(analysisId);
        AnalysisAttemptService.AttemptContext attempt =
                attemptService.prepare(analysisId, "context-worker", provider).orElseThrow();
        GenerativeAiResponse response = successResponse();
        var canonical = objectMapper.treeToValue(response.structuredOutput(),
                com.mnk.identipatia.analysis.result.v3.AnalysisResultV3.class);
        org.mockito.Mockito.doThrow(new IllegalStateException("synthetic context failure"))
                .when(reportContextService).bindToActiveDisclaimer(
                        org.mockito.ArgumentMatchers.eq(analysisId), any(Instant.class),
                        org.mockito.ArgumentMatchers.eq("analysis-result/3.0"),
                        org.mockito.ArgumentMatchers.any(com.mnk.identipatia.audit.AuditContext.class));

        assertThatThrownBy(() -> attemptService.succeed(analysisId, attempt.invocationId(),
                "context-worker", response, canonical))
                .isInstanceOf(IllegalStateException.class)
                .hasMessage("synthetic context failure");
        assertThat(analysisRepository.findById(analysisId).orElseThrow().getStatus())
                .isEqualTo(AnalysisStatus.ANALYZING);
        assertThat(resultRepository.findById(analysisId)).isEmpty();
        assertThat(reportContextRepository.findById(analysisId)).isEmpty();
        assertThat(invocationRepository.findById(attempt.invocationId()).orElseThrow().getStatus())
                .isEqualTo(AiInvocationStatus.STARTED);
    }

    private Browser acceptedBrowser() throws Exception {
        return browser(true);
    }

    private User user(String type, String status) {
        User user = new User();
        user.setDoi("F14C-" + UUID.randomUUID());
        user.setDoiType("DNI");
        user.setUserType(type);
        user.setStatus(status);
        user.setPassword("unused-for-direct-jwt-test");
        return userRepository.saveAndFlush("STANDARD".equals(type)
                ? fixtures().registered(user) : fixtures().inserted(user));
    }

    private org.springframework.test.web.servlet.ResultActions postAdminAnalysis(String token, String description)
            throws Exception {
        return mockMvc.perform(post("/analyses/text")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + token)
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(java.util.Map.of("description", description))));
    }

    private org.springframework.test.web.servlet.ResultActions postAdminAnalysis(
            String token, String description, String idempotencyKey) throws Exception {
        return mockMvc.perform(post("/analyses/text")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + token)
                .header("Idempotency-Key", idempotencyKey)
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(java.util.Map.of("description", description))));
    }

    private org.springframework.test.web.servlet.ResultActions getAdminAnalysis(String token, UUID analysisId)
            throws Exception {
        return mockMvc.perform(get("/analyses/{analysisId}", analysisId)
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + token));
    }

    private Browser browser(boolean acceptConsent) throws Exception {
        User user = new User();
        user.setDoi("F13-" + UUID.randomUUID());
        user.setDoiType("DNI");
        user.setUserType("STANDARD");
        user.setStatus("A");
        userRepository.saveAndFlush(fixtures().registered(user));
        Csrf csrf = csrf();
        MvcResult sessionResult = mockMvc.perform(post("/standard-sessions")
                        .cookie(csrf.cookie()).header("X-XSRF-TOKEN", csrf.token())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"doi\":\"" + user.getDoi() + "\",\"doiType\":\"DNI\"}"))
                .andExpect(status().isCreated()).andReturn();
        Cookie sessionCookie = sessionResult.getResponse().getCookie("IDENTIPAT_STANDARD_SESSION");
        StandardSession session = sessionRepository.findAll().stream()
                .filter(value -> value.getUser().getUserId().equals(user.getUserId())).findFirst().orElseThrow();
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

    private Csrf csrf() throws Exception {
        MvcResult result = mockMvc.perform(get("/standard-session/csrf"))
                .andExpect(status().isOk()).andReturn();
        return new Csrf(result.getResponse().getCookie("XSRF-TOKEN"),
                json(result).path("token").asText());
    }

    private org.springframework.test.web.servlet.ResultActions postAnalysis(Browser browser, String description)
            throws Exception {
        return mockMvc.perform(post("/analyses/text").cookie(browser.session(), browser.csrf().cookie())
                .header("X-XSRF-TOKEN", browser.csrf().token()).contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(java.util.Map.of("description", description))));
    }

    private org.springframework.test.web.servlet.ResultActions postAnalysis(
            Browser browser, String description, String idempotencyKey) throws Exception {
        return mockMvc.perform(post("/analyses/text").cookie(browser.session(), browser.csrf().cookie())
                .header("X-XSRF-TOKEN", browser.csrf().token())
                .header("Idempotency-Key", idempotencyKey)
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(java.util.Map.of("description", description))));
    }

    private org.springframework.test.web.servlet.ResultActions getAnalysis(Browser browser, UUID analysisId)
            throws Exception {
        return mockMvc.perform(get("/analyses/{analysisId}", analysisId).cookie(browser.session()));
    }

    private UUID id(MvcResult result) throws Exception {
        return UUID.fromString(json(result).path("analysisId").asText());
    }

    private JsonNode json(MvcResult result) throws Exception {
        return objectMapper.readTree(result.getResponse().getContentAsString());
    }

    private GenerativeAiResponse successResponse() throws Exception {
        JsonNode structured = objectMapper.readTree("""
                {
                  "schemaVersion":"analysis-result/3.0",
                  "summary":"La descripción presenta una posible solución tecnológica.",
                  "protectionOptions":[{
                    "type":"INVENTION_PATENT",
                    "applicability":"POSSIBLE",
                    "protectedSubjectMatter":"El mecanismo eléctrico modular de control",
                    "rationale":"La descripción plantea características técnicas.",
                    "legalBasis":[{"instrument":"DECISION_486","articles":["14"]}]
                  }],
                  "patentScreening":{
                    "applicable":true,
                    "article15":{"assessment":"NO_POTENTIAL_MATCH","rationale":"No se observan coincidencias.","matches":[]},
                    "article20":{"assessment":"NO_POTENTIAL_MATCH","rationale":"No se observan coincidencias.","matches":[]}
                  },
                  "geneticResourceAccess":{
                    "assessment":"NOT_INDICATED",
                    "rationale":"La descripción no menciona recursos genéticos.",
                    "missingInformation":[]
                  },
                  "traditionalKnowledgeAccess":{
                    "assessment":"NOT_INDICATED",
                    "rationale":"La descripción no menciona conocimientos colectivos indígenas.",
                    "missingInformation":[]
                  },
                  "observations":[],
                  "warnings":["No se realizó una búsqueda de antecedentes."]
                }
                """);
        return new GenerativeAiResponse(
                new ProviderExecution("fake", "fake-model", "response-1"),
                structured, objectMapper.readTree("{\"response\":\"raw\"}"),
                new TokenUsage(10L, 5L, 15L, objectMapper.readTree("{\"cached\":0}")),
                "completed", 25L);
    }

    private static GenerativeAiException timeout(boolean retryable) {
        return new GenerativeAiException(GenerativeAiErrorType.TIMEOUT, "fake", retryable,
                "The generative AI provider request timed out", null);
    }

    private static GenerativeAiException contentBlocked(String finishReason) {
        return contentBlocked(finishReason, false);
    }

    private static GenerativeAiException contentBlocked(String finishReason, boolean retryable) {
        return new GenerativeAiException(GenerativeAiErrorType.CONTENT_BLOCKED, "fake", retryable,
                "Gemini restricted processing of the request", null, finishReason);
    }

    private record Csrf(Cookie cookie, String token) {
    }

    private record Browser(Cookie session, Csrf csrf, UUID sessionId, Long userId) {
    }
}
