package com.mnk.identipatia.analysis;

import com.mnk.identipatia.provisioning.e.EIsolatedDatabase;
import com.mnk.identipatia.provisioning.e.EIntegralStopListener.FunctionalScenario;
import com.mnk.identipatia.provisioning.e.EV18Fixtures;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.junit.jupiter.api.AfterEach;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.mnk.identipatia.ai.GenerativeAiProvider;
import com.mnk.identipatia.ai.model.GenerativeAiResponse;
import com.mnk.identipatia.ai.model.ProviderExecution;
import com.mnk.identipatia.ai.model.TokenUsage;
import com.mnk.identipatia.ai.config.AiProperties;
import com.mnk.identipatia.analysis.model.Analysis;
import com.mnk.identipatia.analysis.model.AnalysisStatus;
import com.mnk.identipatia.analysis.repository.AiInvocationRepository;
import com.mnk.identipatia.analysis.repository.AnalysisImageDocumentRepository;
import com.mnk.identipatia.analysis.repository.AnalysisInputRepository;
import com.mnk.identipatia.analysis.repository.AnalysisRepository;
import com.mnk.identipatia.analysis.service.AnalysisImageRetentionService;
import com.mnk.identipatia.analysis.service.AnalysisCreationPersistenceService;
import com.mnk.identipatia.analysis.model.AnalysisInputType;
import com.mnk.identipatia.analysis.service.ImagePreparationPort;
import com.mnk.identipatia.analysis.worker.AnalysisAttemptService;
import com.mnk.identipatia.analysis.worker.AnalysisWorker;
import com.mnk.identipatia.model.User;
import com.mnk.identipatia.legal.repository.LegalDocumentHistoryRepository;
import com.mnk.identipatia.legal.repository.LegalDocumentRepository;
import com.mnk.identipatia.legal.repository.UserTermsAcceptanceRepository;
import com.mnk.identipatia.repository.ConsentEventRepository;
import com.mnk.identipatia.repository.StandardSessionRepository;
import com.mnk.identipatia.repository.UserRepository;
import com.mnk.identipatia.service.JwtService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.http.HttpHeaders;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockMultipartFile;
import jakarta.servlet.http.Cookie;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;

import java.time.Instant;
import java.security.MessageDigest;
import java.util.Base64;
import java.util.HexFormat;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.reset;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest(properties = {
        "app.ai.enabled=true",
        "app.ai.provider=openai",
        "app.ai.openai.api-key=test-key-never-sent",
        "app.ai.openai.model=test-model",
        "app.analysis.worker-enabled=false",
        "app.analysis.admission.enabled=true",
        "app.analysis.idempotency.required=false",
        "app.analysis.image.enabled=true",
        "app.analysis.image.retention=1s"
})
@AutoConfigureMockMvc
@ActiveProfiles("test")
@org.junit.jupiter.api.parallel.ResourceLock("IDENTIPAT_E_PORT")
@org.junit.jupiter.api.parallel.Execution(org.junit.jupiter.api.parallel.ExecutionMode.SAME_THREAD)
@org.springframework.test.annotation.DirtiesContext(classMode = org.springframework.test.annotation.DirtiesContext.ClassMode.AFTER_EACH_TEST_METHOD)
class ImageAnalysisIntegrationTest {
    private static final byte[] ORIGINAL = {(byte) 0x89, 'P', 'N', 'G', 13, 10, 26, 10, 1};
    private static final byte[] NORMALIZED = {(byte) 0x89, 'P', 'N', 'G', 13, 10, 26, 10, 2};

    private static EIsolatedDatabase database;
    private static final java.util.concurrent.atomic.AtomicInteger SCENARIO =
            new java.util.concurrent.atomic.AtomicInteger();

    @DynamicPropertySource
    static void provision(DynamicPropertyRegistry registry) throws Exception {
        database = EIsolatedDatabase.open("image_analysis_" + SCENARIO.incrementAndGet());
        database.register(registry);
    }

    @AfterEach
    void closeDatabase() {
        if (database != null) { database.close(); database = null; }
    }

    private EV18Fixtures fixtures() { return new EV18Fixtures(database); }

    @Autowired MockMvc mvc;
    @Autowired ObjectMapper mapper;
    @Autowired UserRepository users;
    @Autowired StandardSessionRepository sessions;
    @Autowired ConsentEventRepository consents;
    @Autowired UserTermsAcceptanceRepository acceptances;
    @Autowired LegalDocumentRepository legalDocuments;
    @Autowired LegalDocumentHistoryRepository legalHistory;
    @Autowired AnalysisRepository analyses;
    @Autowired AnalysisInputRepository inputs;
    @Autowired AnalysisImageDocumentRepository images;
    @Autowired AiInvocationRepository invocations;
    @Autowired AnalysisAttemptService attempts;
    @Autowired AnalysisWorker worker;
    @Autowired AnalysisImageRetentionService retention;
    @Autowired AnalysisCreationPersistenceService creation;
    @Autowired JwtService jwt;
    @Autowired JdbcTemplate jdbc;

    @MockBean GenerativeAiProvider provider;
    @MockBean AiProperties aiProperties;
    @MockBean ImagePreparationPort preparation;

    private String bearer;
    private User adminUser;

    @BeforeEach
    void setUp() {
        reset(provider, aiProperties, preparation);
        when(provider.providerId()).thenReturn("fake");
        when(aiProperties.enabled()).thenReturn(true);
        when(preparation.available()).thenReturn(true);
        when(provider.supportsAttachment("image/jpeg")).thenReturn(true);
        when(provider.supportsAttachment("image/png")).thenReturn(true);
        when(preparation.prepare(any(), eq("image/png"))).thenReturn(
                new ImagePreparationPort.PreparedImage(NORMALIZED, "image/png", 10, 10, "fake-v1"));
        User admin = new User();
        admin.setDoi("IMG-" + UUID.randomUUID());
        admin.setDoiType("DNI");
        admin.setUserType("ADMIN");
        admin.setStatus("A");
        admin.setPassword("unused-for-direct-jwt-test");
        adminUser = users.saveAndFlush(fixtures().inserted(admin));
        bearer = "Bearer " + jwt.generateToken(admin.getDoi());
    }

    @Test
    @FunctionalScenario
    void acceptedReplayPersistsNormalizedBytesOnceAndConflictsOnDescription() throws Exception {
        String key = UUID.randomUUID().toString();
        String first = mvc.perform(multipart("/analyses/image")
                        .file(image(ORIGINAL)).param("description", "  contexto  ")
                        .header(HttpHeaders.AUTHORIZATION, bearer).header("Idempotency-Key", key))
                .andExpect(status().isAccepted())
                .andExpect(jsonPath("$.status").value("RECEIVED"))
                .andReturn().getResponse().getContentAsString();
        String replay = mvc.perform(multipart("/analyses/image")
                        .file(new MockMultipartFile("file", "other-name.png", "image/png", ORIGINAL))
                        .param("description", "contexto")
                        .header(HttpHeaders.AUTHORIZATION, bearer).header("Idempotency-Key", key))
                .andExpect(status().isAccepted()).andReturn().getResponse().getContentAsString();
        UUID id = UUID.fromString(mapper.readTree(first).path("analysisId").asText());
        assertThat(mapper.readTree(replay).path("analysisId").asText()).isEqualTo(id.toString());
        assertThat(analyses.count()).isEqualTo(1);
        assertThat(images.count()).isEqualTo(1);
        assertThat(images.findById(id).orElseThrow().getContent()).isEqualTo(NORMALIZED);
        assertThat(images.findById(id).orElseThrow().getOriginalSizeBytes()).isEqualTo(ORIGINAL.length);
        assertThat(images.findById(id).orElseThrow().getSha256()).isEqualTo(sha256(NORMALIZED));
        assertThat(images.findById(id).orElseThrow().getOriginalSha256()).isEqualTo(sha256(ORIGINAL));
        assertThat(images.findById(id).orElseThrow().getWidth()).isEqualTo(10);
        assertThat(inputs.findById(id).orElseThrow().getProcessedText()).isEqualTo("contexto");
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM \"USR_IDENTIPAT_IA\".\"TT_ADMISION_ANALISIS\" WHERE \"VC_ESTADO\"='ACCEPTED'", Long.class))
                .isEqualTo(1L);
        mvc.perform(multipart("/analyses/image").file(image(ORIGINAL))
                        .param("description", "distinto")
                        .header(HttpHeaders.AUTHORIZATION, bearer).header("Idempotency-Key", key))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("IDEMPOTENCY_KEY_CONFLICT"));
        byte[] differentBytes = ORIGINAL.clone();
        differentBytes[differentBytes.length - 1] = 3;
        mvc.perform(multipart("/analyses/image").file(image(differentBytes))
                        .param("description", "contexto")
                        .header(HttpHeaders.AUTHORIZATION, bearer).header("Idempotency-Key", key))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("IDEMPOTENCY_KEY_CONFLICT"));
        assertThat(images.count()).isEqualTo(1);
    }

    @Test
    @FunctionalScenario
    void invalidPreparationReleasesClaimAndDoesNotWriteAnalysis() throws Exception {
        when(preparation.prepare(any(), eq("image/png"))).thenReturn(
                new ImagePreparationPort.PreparedImage(NORMALIZED, "image/png", 50_000, 50_000, "fake-v1"));
        mvc.perform(multipart("/analyses/image").file(image(ORIGINAL))
                        .header(HttpHeaders.AUTHORIZATION, bearer).header("Idempotency-Key", UUID.randomUUID()))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.code").value("IMAGE_DIMENSION_LIMIT_EXCEEDED"));
        assertThat(analyses.count()).isZero();
        assertThat(images.count()).isZero();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM \"USR_IDENTIPAT_IA\".\"TT_ADMISION_ANALISIS\" WHERE \"VC_ESTADO\"='RESERVED'", Long.class))
                .isZero();
    }

    @Test
    void multipleFilesAndInvalidBearerAreRejectedWithoutPersistence() throws Exception {
        mvc.perform(multipart("/analyses/image").file(image(ORIGINAL)).file(image(ORIGINAL))
                        .header(HttpHeaders.AUTHORIZATION, bearer))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.code").value("INVALID_IMAGE"));
        mvc.perform(multipart("/analyses/image").file(image(ORIGINAL))
                        .header(HttpHeaders.AUTHORIZATION, "Bearer invalid-token"))
                .andExpect(status().isUnauthorized());
        assertThat(analyses.count()).isZero();
        assertThat(images.count()).isZero();
    }

    @Test
    @FunctionalScenario
    void unavailablePreparationRejectsBeforeClaimOrReservation() throws Exception {
        when(preparation.available()).thenReturn(false);
        mvc.perform(multipart("/analyses/image").file(image(ORIGINAL))
                        .header(HttpHeaders.AUTHORIZATION, bearer)
                        .header("Idempotency-Key", UUID.randomUUID().toString()))
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.code").value("IMAGE_ANALYSIS_UNAVAILABLE"));
        assertThat(analyses.count()).isZero();
        assertThat(images.count()).isZero();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM \"USR_IDENTIPAT_IA\".\"TT_ADMISION_ANALISIS\"", Long.class)).isZero();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM \"USR_IDENTIPAT_IA\".\"TE_IDEMPOTENCIA_ANALISIS\"", Long.class)).isZero();
        verify(preparation, never()).prepare(any(), any());
    }

    @Test
    @ExtendWith(OutputCaptureExtension.class)
    void validAndInvalidRequestsDoNotLogSyntheticContent(CapturedOutput output) throws Exception {
        String marker = "synthetic-image-secret-" + UUID.randomUUID();
        byte[] original = new byte[ORIGINAL.length + marker.length()];
        System.arraycopy(ORIGINAL, 0, original, 0, ORIGINAL.length);
        System.arraycopy(marker.getBytes(java.nio.charset.StandardCharsets.US_ASCII), 0,
                original, ORIGINAL.length, marker.length());
        String accepted = mvc.perform(multipart("/analyses/image")
                        .file(new MockMultipartFile("file", marker + ".png", "image/png", original))
                        .param("description", marker)
                        .header(HttpHeaders.AUTHORIZATION, bearer))
                .andExpect(status().isAccepted()).andReturn().getResponse().getContentAsString();
        UUID id = UUID.fromString(mapper.readTree(accepted).path("analysisId").asText());
        String rejected = mvc.perform(multipart("/analyses/image")
                        .file(new MockMultipartFile("file", marker + ".jpg", "image/jpeg", original))
                        .param("description", marker)
                        .header(HttpHeaders.AUTHORIZATION, bearer))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.code").value("INVALID_IMAGE"))
                .andReturn().getResponse().getContentAsString();
        assertThat(accepted).doesNotContain(marker);
        assertThat(rejected).doesNotContain(marker);
        assertThat(inputs.findById(id).orElseThrow().getSourceMetadata().toString())
                .doesNotContain(marker);
        assertThat(invocations.count()).isZero();
        assertThat(output.getAll()).doesNotContain(marker)
                .doesNotContain(Base64.getEncoder().encodeToString(original));
    }

    @Test
    void standardNeedsSessionConsentAndCsrfAndCannotReadOtherSession() throws Exception {
        mvc.perform(multipart("/analyses/image").file(image(ORIGINAL)))
                .andExpect(status().isForbidden());
        StandardBrowser browser = browser();
        mvc.perform(multipart("/analyses/image").file(image(ORIGINAL))
                        .cookie(browser.session(), browser.csrfCookie())
                        .header("X-XSRF-TOKEN", browser.csrfToken()))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("CONSENT_REQUIRED"));
        mvc.perform(post("/standard-session/consent")
                        .cookie(browser.session(), browser.csrfCookie())
                        .header("X-XSRF-TOKEN", browser.csrfToken())
                        .contentType("application/json")
                        .content("{\"contentHash\":\"" + fixtures().currentLegalHash()
                                + "\",\"decision\":\"ACCEPTED\"}"))
                .andExpect(status().isOk());
        mvc.perform(multipart("/analyses/image").file(image(ORIGINAL))
                        .cookie(browser.session(), browser.csrfCookie()))
                .andExpect(status().isForbidden());
        String response = mvc.perform(multipart("/analyses/image").file(image(ORIGINAL))
                        .cookie(browser.session(), browser.csrfCookie())
                        .header("X-XSRF-TOKEN", browser.csrfToken()))
                .andExpect(status().isAccepted()).andReturn().getResponse().getContentAsString();
        UUID id = UUID.fromString(mapper.readTree(response).path("analysisId").asText());
        StandardBrowser other = browser();
        mvc.perform(get("/analyses/{analysisId}", id).cookie(other.session()))
                .andExpect(status().isNotFound());
    }

    @Test
    @FunctionalScenario
    void corruptDocumentFailsWithoutCallingProviderAndPendingDocumentSurvivesRetention() throws Exception {
        String response = mvc.perform(multipart("/analyses/image").file(image(ORIGINAL))
                        .header(HttpHeaders.AUTHORIZATION, bearer))
                .andExpect(status().isAccepted()).andReturn().getResponse().getContentAsString();
        UUID id = UUID.fromString(mapper.readTree(response).path("analysisId").asText());
        jdbc.update("UPDATE \"USR_IDENTIPAT_IA\".\"TT_ANALISIS\" SET \"DT_ULTIMO_CAMBIO\" = ?, \"VC_USR_UPD\"=?, \"DT_FECHA_UPD\"=clock_timestamp(), \"VC_HOST_UPD\"=? WHERE \"UU_ID_ANALISIS\" = ?",
                java.sql.Timestamp.from(Instant.now().minusSeconds(10)), fixtures().admin().actor(), fixtures().admin().host(), id);
        assertThat(retention.deleteExpiredTerminalDocuments()).isZero();
        assertThat(images.count()).isEqualTo(1);
        var document = images.findById(id).orElseThrow();
        document.setSha256("a".repeat(64));
        fixtures().corruptImageShaForNegativeCase(id, document.getSha256());
        Analysis analysis = analyses.findById(id).orElseThrow();
        analysis.setStatus(AnalysisStatus.ANALYZING);
        analysis.setLeaseOwner("image-test-worker");
        analysis.setLeaseUntil(Instant.now().plusSeconds(60));
        analyses.saveAndFlush(fixtures().updated(analysis));
        assertThat(attempts.prepare(id, "image-test-worker", provider)).isEmpty();
        assertThat(analyses.findById(id).orElseThrow().getFailureCode())
                .isEqualTo("IMAGE_DOCUMENT_UNAVAILABLE");
        verify(provider, never()).generate(any());
    }

    @Test
    @FunctionalScenario
    void changedOriginalMediaTypeMetadataFailsBeforeInvocation() throws Exception {
        String accepted = mvc.perform(multipart("/analyses/image").file(image(ORIGINAL))
                        .header(HttpHeaders.AUTHORIZATION, bearer))
                .andExpect(status().isAccepted()).andReturn().getResponse().getContentAsString();
        UUID id = UUID.fromString(mapper.readTree(accepted).path("analysisId").asText());
        var input = inputs.findById(id).orElseThrow();
        var metadata = (com.fasterxml.jackson.databind.node.ObjectNode) input.getSourceMetadata().deepCopy();
        metadata.put("originalMediaType", "image/jpeg");
        input.setSourceMetadata(metadata);
        fixtures().replaceInputMetadataForNegativeCase(id, metadata);
        Analysis analysis = analyses.findById(id).orElseThrow();
        analysis.setStatus(AnalysisStatus.ANALYZING);
        analysis.setLeaseOwner("image-test-worker");
        analysis.setLeaseUntil(Instant.now().plusSeconds(60));
        analyses.saveAndFlush(fixtures().updated(analysis));
        assertThat(attempts.prepare(id, "image-test-worker", provider)).isEmpty();
        assertThat(analyses.findById(id).orElseThrow().getFailureCode())
                .isEqualTo("IMAGE_DOCUMENT_UNAVAILABLE");
        assertThat(invocations.count()).isZero();
        verify(provider, never()).generate(any());
    }

    @Test
    void imageInsertionFailureRollsBackAnalysisAndInput() {
        var invalid = new AnalysisCreationPersistenceService.ImageDocumentPayload(
                NORMALIZED, "image/png", "invalid-hash", "a".repeat(64), ORIGINAL.length,
                10, 10, "fake-v1");
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> creation.create(
                        EV18Fixtures.adminAccess(adminUser), AnalysisInputType.IMAGE,
                        null, null, mapper.createObjectNode(), null, null, invalid))
                .isInstanceOf(org.springframework.dao.DataIntegrityViolationException.class)
                .hasStackTraceContaining("CK_DOC_IMG_03");
        assertThat(analyses.count()).isZero();
        assertThat(inputs.count()).isZero();
        assertThat(images.count()).isZero();
    }

    @Test
    @FunctionalScenario
    void workerPreparesImagePromptAttachmentAndRetentionOnlyDeletesTerminalImage() throws Exception {
        String response = mvc.perform(multipart("/analyses/image").file(image(ORIGINAL))
                        .header(HttpHeaders.AUTHORIZATION, bearer))
                .andExpect(status().isAccepted()).andReturn().getResponse().getContentAsString();
        UUID id = UUID.fromString(mapper.readTree(response).path("analysisId").asText());
        Analysis analysis = analyses.findById(id).orElseThrow();
        analysis.setStatus(AnalysisStatus.ANALYZING);
        analysis.setLeaseOwner("image-test-worker");
        analysis.setLeaseUntil(Instant.now().plusSeconds(60));
        analyses.saveAndFlush(fixtures().updated(analysis));
        var prepared = attempts.prepare(id, "image-test-worker", provider).orElseThrow();
        assertThat(prepared.request().prompt().reference().promptId())
                .isEqualTo("intellectual-property-image-analysis");
        assertThat(prepared.request().prompt().reference().version()).isEqualTo("1.2");
        assertThat(prepared.request().attachments()).singleElement().satisfies(attachment -> {
            assertThat(attachment.mediaType()).isEqualTo("image/png");
            assertThat(attachment.content()).isEqualTo(NORMALIZED);
        });
        verify(provider, never()).generate(any());
        assertThat(invocations.count()).isEqualTo(1);
        var invocation = invocations.findAll().getFirst();
        assertThat(invocation.getRequestParameters().path("attachmentSha256").asText())
                .isEqualTo(sha256(NORMALIZED));
        assertThat(invocation.getRequestParameters().toString())
                .doesNotContain("private-name", "contexto", "base64", "exif");
        assertThat(retention.deleteExpiredTerminalDocuments()).isZero();
        analysis.setStatus(AnalysisStatus.FAILED);
        analysis.setFailedAt(Instant.now());
        analysis.setFailureCode("WORKER_PROCESSING_ERROR");
        analysis.setFailureMessage("Synthetic terminal state");
        analysis.setLeaseOwner(null);
        analysis.setLeaseUntil(null);
        analyses.saveAndFlush(fixtures().updated(analysis));
        jdbc.update("UPDATE \"USR_IDENTIPAT_IA\".\"TT_ANALISIS\" SET \"DT_ULTIMO_CAMBIO\" = ?, \"VC_USR_UPD\"=?, \"DT_FECHA_UPD\"=clock_timestamp(), \"VC_HOST_UPD\"=? WHERE \"UU_ID_ANALISIS\" = ?",
                java.sql.Timestamp.from(Instant.now().minusSeconds(10)), fixtures().admin().actor(), fixtures().admin().host(), id);
        jdbc.update("""
                INSERT INTO "USR_IDENTIPAT_IA"."TT_DOCUMENTO_PDF_ANALISIS"
                    ("UU_ID_ANALISIS", "BY_CONTENIDO", "VC_TIPO_MEDIA", "NU_TAMANO_BYTES", "VC_SHA256", "DT_FECHA_INS", "VC_USR_INS", "VC_HOST_INS")
                VALUES (?, ?, 'application/pdf', 5, ?, now(), ?, ?)
                """, id, "%PDF-".getBytes(java.nio.charset.StandardCharsets.US_ASCII), "a".repeat(64),
                fixtures().admin().actor(), fixtures().admin().host());
        assertThat(retention.deleteExpiredTerminalDocuments()).isEqualTo(1);
        assertThat(images.count()).isZero();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM \"USR_IDENTIPAT_IA\".\"TT_DOCUMENTO_PDF_ANALISIS\"", Long.class))
                .isEqualTo(1L);
    }

    @Test
    @FunctionalScenario
    void fakeProviderCompletesImageAnalysisWithExistingResultSchema() throws Exception {
        String accepted = mvc.perform(multipart("/analyses/image").file(image(ORIGINAL))
                        .header(HttpHeaders.AUTHORIZATION, bearer))
                .andExpect(status().isAccepted()).andReturn().getResponse().getContentAsString();
        UUID id = UUID.fromString(mapper.readTree(accepted).path("analysisId").asText());
        var structured = mapper.readTree("""
                {
                  "schemaVersion":"analysis-result/3.0",
                  "summary":"La imagen muestra una apariencia visual; se requiere más contexto.",
                  "protectionOptions":[],
                  "patentScreening":{"applicable":false,
                    "article15":{"assessment":"NO_POTENTIAL_MATCH","rationale":"Sin datos técnicos.","matches":[]},
                    "article20":{"assessment":"NO_POTENTIAL_MATCH","rationale":"Sin datos técnicos.","matches":[]}},
                  "geneticResourceAccess":{"assessment":"NOT_INDICATED",
                    "rationale":"No se observa indicio de acceso.","missingInformation":[]},
                  "traditionalKnowledgeAccess":{"assessment":"NOT_INDICATED",
                    "rationale":"No se observa indicio de uso.","missingInformation":[]},
                  "observations":[], "warnings":["Se requiere información adicional."]
                }
                """);
        when(provider.generate(any())).thenReturn(new GenerativeAiResponse(
                new ProviderExecution("fake", "fake-model", "image-test"),
                structured, mapper.createObjectNode(),
                new TokenUsage(10L, 5L, 15L, mapper.createObjectNode()), "STOP", 1L));
        assertThat(worker.processOneSynchronously()).isTrue();
        assertThat(analyses.findById(id).orElseThrow().getStatus())
                .as("failure code: %s", analyses.findById(id).orElseThrow().getFailureCode())
                .isEqualTo(AnalysisStatus.COMPLETED);
        assertThat(invocations.count()).isEqualTo(1);
        mvc.perform(get("/analyses/{analysisId}", id)
                        .header(HttpHeaders.AUTHORIZATION, bearer))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.result.schemaVersion").value("analysis-result/3.0"));
    }

    private static MockMultipartFile image(byte[] content) {
        return new MockMultipartFile("file", "private-name.png", "image/png", content);
    }

    private static String sha256(byte[] bytes) throws Exception {
        return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
    }

    private StandardBrowser browser() throws Exception {
        User standard = new User();
        standard.setDoi("IMG-STANDARD-" + UUID.randomUUID());
        standard.setDoiType("DNI");
        standard.setUserType("STANDARD");
        standard.setStatus("A");
        standard.setPassword("unused");
        users.saveAndFlush(fixtures().registered(standard));
        var csrfResponse = mvc.perform(get("/standard-session/csrf"))
                .andExpect(status().isOk()).andReturn();
        Cookie csrfCookie = csrfResponse.getResponse().getCookie("XSRF-TOKEN");
        String csrfToken = mapper.readTree(csrfResponse.getResponse().getContentAsString())
                .path("token").asText();
        var sessionResponse = mvc.perform(post("/standard-sessions")
                        .cookie(csrfCookie).header("X-XSRF-TOKEN", csrfToken)
                        .contentType("application/json")
                        .content("{\"doi\":\"" + standard.getDoi() + "\",\"doiType\":\"DNI\"}"))
                .andExpect(status().isCreated()).andReturn();
        return new StandardBrowser(sessionResponse.getResponse().getCookie("IDENTIPAT_STANDARD_SESSION"),
                csrfCookie, csrfToken);
    }

    private record StandardBrowser(Cookie session, Cookie csrfCookie, String csrfToken) {
    }
}
