package com.mnk.identipatia.guidance;

import com.mnk.identipatia.provisioning.e.EIsolatedDatabase;
import com.mnk.identipatia.provisioning.e.EV18Fixtures;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.junit.jupiter.api.AfterEach;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.mnk.identipatia.analysis.model.Analysis;
import com.mnk.identipatia.analysis.model.AnalysisInputType;
import com.mnk.identipatia.analysis.model.AnalysisStatus;
import com.mnk.identipatia.analysis.model.StoredAnalysisResult;
import com.mnk.identipatia.analysis.repository.AnalysisRepository;
import com.mnk.identipatia.analysis.repository.StoredAnalysisResultRepository;
import com.mnk.identipatia.analysis.result.v2.ProtectionType;
import com.mnk.identipatia.guidance.dto.ProtectionGuideCreateRequest;
import com.mnk.identipatia.guidance.dto.ProtectionGuideUpdateRequest;
import com.mnk.identipatia.guidance.model.ProtectionGuideStatus;
import com.mnk.identipatia.guidance.repository.ProtectionGuideRepository;
import com.mnk.identipatia.guidance.service.ProtectionGuideContentHasher;
import com.mnk.identipatia.guidance.service.ProtectionGuideSanitizer;
import com.mnk.identipatia.guidance.service.ProtectionGuideService;
import com.mnk.identipatia.model.User;
import com.mnk.identipatia.repository.UserRepository;
import com.mnk.identipatia.service.JwtService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;

import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@org.junit.jupiter.api.parallel.ResourceLock("IDENTIPAT_E_PORT")
@org.junit.jupiter.api.parallel.Execution(org.junit.jupiter.api.parallel.ExecutionMode.SAME_THREAD)
@org.springframework.test.annotation.DirtiesContext(classMode = org.springframework.test.annotation.DirtiesContext.ClassMode.AFTER_EACH_TEST_METHOD)
class GuidanceIntegrationTest {
    private static EIsolatedDatabase database;
    private static final java.util.concurrent.atomic.AtomicInteger SCENARIO =
            new java.util.concurrent.atomic.AtomicInteger();

    @DynamicPropertySource
    static void provision(DynamicPropertyRegistry registry) throws Exception {
        database = EIsolatedDatabase.open("guidance_" + SCENARIO.incrementAndGet());
        database.register(registry);
    }

    @AfterEach
    void closeDatabase() {
        if (database != null) { database.close(); database = null; }
    }

    private EV18Fixtures fixtures() { return new EV18Fixtures(database); }

    @Autowired MockMvc mockMvc;
    @Autowired ObjectMapper objectMapper;
    @Autowired JdbcTemplate jdbc;
    @Autowired UserRepository userRepository;
    @Autowired AnalysisRepository analysisRepository;
    @Autowired StoredAnalysisResultRepository resultRepository;
    @Autowired ProtectionGuideRepository guideRepository;
    @Autowired ProtectionGuideService guideService;
    @Autowired ProtectionGuideSanitizer sanitizer;
    @Autowired ProtectionGuideContentHasher hasher;
    @Autowired JwtService jwtService;

    @Test
    void migrationSeedsSevenSafeActiveGuidesWithMatchingCanonicalHashesAndCounters() {
        var guides = guideRepository.findAll();
        assertThat(guides).hasSize(database.manifest().guides().size()).allSatisfy(guide -> {
            var approved = database.manifest().guides().stream()
                    .filter(value -> value.id().equals(guide.getGuideId())).findFirst().orElseThrow();
            assertThat(guide.getVersion()).isEqualTo(approved.version());
            assertThat(guide.getStatus().name()).isEqualTo(approved.status());
            assertThat(guide.getCreatedBy()).isNull();
            assertThat(guide.getNextStepsContentHtml())
                    .isEqualTo(sanitizer.sanitize(guide.getNextStepsContentHtml()));
            assertThat(guide.getContentSha256()).isEqualTo(hasher.sha256(guide.getProtectionType(),
                    guide.getShortDescription(), guide.getNextStepsContentHtml()));
        });
        assertThat(jdbc.queryForObject(
                "select count(*) from \"USR_IDENTIPAT_IA\".\"TG_CONTADOR_VERSION_GUIA\"", Integer.class))
                .isEqualTo(7);
        for (ProtectionType type : ProtectionType.values()) {
            long highest = database.manifest().guides().stream()
                    .filter(value -> value.type() == type).mapToLong(value -> value.version()).max().orElseThrow();
            assertThat(fixtures().nextGuideVersion(type.name())).isEqualTo(highest + 1);
        }
        assertThat(org.assertj.core.api.Assertions.catchThrowable(() -> jdbc.update("""
                insert into "USR_IDENTIPAT_IA"."TC_GUIA_PROTECCION"
                ("UU_ID_GUIA","VC_TIPO_PROTECCION","NU_VERSION","VC_ESTADO","VC_DESCRIPCION_CORTA",
                 "CL_CONTENIDO_PASOS_HTML","CH_HASH_CONTENIDO","VC_ORIGEN_REGISTRO",
                 "NU_ID_USUARIO_CREADOR","DT_FECHA_INS","DT_FECHA_ACTIVACION",
                 "DT_ULTIMA_VERIFICACION","VC_USR_INS","VC_HOST_INS")
                select gen_random_uuid(),"VC_TIPO_PROTECCION",?,'ACTIVE',"VC_DESCRIPCION_CORTA",
                    "CL_CONTENIDO_PASOS_HTML","CH_HASH_CONTENIDO",'ADMIN',?,current_timestamp,
                    current_timestamp,current_timestamp,?,?
                from "USR_IDENTIPAT_IA"."TC_GUIA_PROTECCION"
                where "VC_TIPO_PROTECCION"='UTILITY_MODEL' and "VC_ESTADO"='ACTIVE'
                """, fixtures().nextGuideVersion("UTILITY_MODEL"), fixtures().initialAdminId(),
                fixtures().admin().actor(),
                fixtures().admin().host()))).isNotNull();
    }

    @Test
    void adminLifecycleSanitizesPersistentHtmlAndGuidanceDynamicallyResolvesCurrentActive() throws Exception {
        User admin = admin();
        String token = jwtService.generateToken(admin.getDoi());
        UUID analysisId = completedAnalysis(admin, resultJson());

        mockMvc.perform(get("/analyses/{id}/guidance", analysisId)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + token))
                .andExpect(status().isOk())
                .andExpect(header().string(HttpHeaders.CACHE_CONTROL, "no-store"))
                .andExpect(jsonPath("$.guidanceVersion").value("analysis-guidance/1.0"))
                .andExpect(jsonPath("$.modalities[0].protectionType").value("UTILITY_MODEL"))
                .andExpect(jsonPath("$.modalities[0].guideVersion").value(fixtures().activeGuideVersion("UTILITY_MODEL")))
                .andExpect(jsonPath("$.modalities[0].nextSteps.contentHtml").isNotEmpty())
                .andExpect(jsonPath("$.modalities[1].protectionType").value("INVENTION_PATENT"))
                .andExpect(jsonPath("$.modalities[1].name").value("Patente de invención"))
                .andExpect(jsonPath("$.modalities[1].applicability").value("UNLIKELY"))
                .andExpect(jsonPath("$.modalities[1].applicabilityLabel").value("La relación es limitada"))
                .andExpect(jsonPath("$.modalities[1].guideVersion").value(fixtures().activeGuideVersion("INVENTION_PATENT")))
                .andExpect(jsonPath("$.modalities[1].shortDescription").isNotEmpty())
                .andExpect(jsonPath("$.modalities[1].lastVerifiedAt").isNotEmpty())
                .andExpect(jsonPath("$.modalities[1].nextSteps").isEmpty());

        mockMvc.perform(get("/admin/protection-guides/active/UTILITY_MODEL")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.protectionType").value("UTILITY_MODEL"))
                .andExpect(jsonPath("$.version").value(fixtures().activeGuideVersion("UTILITY_MODEL")))
                .andExpect(jsonPath("$.status").value("ACTIVE"));

        long nextVersion = fixtures().nextGuideVersion("UTILITY_MODEL");
        String clone = mockMvc.perform(post("/admin/protection-guides/active/UTILITY_MODEL/draft")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + token))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.version").value(nextVersion))
                .andReturn().getResponse().getContentAsString();
        UUID draftId = UUID.fromString(objectMapper.readTree(clone).path("guideId").asText());
        mockMvc.perform(put("/admin/protection-guides/{id}", draftId)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"shortDescription":"Protege mejoras funcionales con una ventaja práctica claramente identificable.",
                                 "nextStepsContentHtml":"<h3 onclick='x'>Nueva orientación</h3><p>Seguro<script>alert(1)</script></p><a href='javascript:alert(1)'>sin destino</a>"}
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.nextStepsContentHtml").value(
                        org.hamcrest.Matchers.not(org.hamcrest.Matchers.containsString("script"))))
                .andExpect(jsonPath("$.nextStepsContentHtml").value(
                        org.hamcrest.Matchers.not(org.hamcrest.Matchers.containsString("onclick"))))
                .andExpect(jsonPath("$.nextStepsContentHtml").value(
                        org.hamcrest.Matchers.not(org.hamcrest.Matchers.containsString("javascript:"))));
        mockMvc.perform(post("/admin/protection-guides/{id}/activate", draftId)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + token))
                .andExpect(status().isOk()).andExpect(jsonPath("$.status").value("ACTIVE"));

        mockMvc.perform(get("/analyses/{id}/guidance", analysisId)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.modalities[0].guideVersion").value(nextVersion))
                .andExpect(jsonPath("$.modalities[0].nextSteps.contentHtml").value(
                        org.hamcrest.Matchers.containsString("Nueva orientación")));
        mockMvc.perform(put("/admin/protection-guides/{id}", draftId)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"shortDescription\":\"Descripción suficientemente larga para ser válida.\",\"nextStepsContentHtml\":\"<p>x</p>\"}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("PROTECTION_GUIDE_IMMUTABLE"));
    }

    @Test
    void statesOwnershipAuthenticationAndUnsupportedResultsUseControlledErrors() throws Exception {
        User owner = admin();
        User other = admin();
        String ownerToken = jwtService.generateToken(owner.getDoi());
        UUID pending = analysis(owner, AnalysisStatus.RECEIVED);
        UUID failed = analysis(owner, AnalysisStatus.FAILED);
        UUID completed = completedAnalysis(owner, resultJson());

        mockMvc.perform(get("/analyses/{id}/guidance", pending)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + ownerToken))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("GUIDANCE_NOT_READY"));
        mockMvc.perform(get("/analyses/{id}/guidance", failed)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + ownerToken))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("GUIDANCE_UNAVAILABLE"));
        mockMvc.perform(get("/analyses/{id}/guidance", completed)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + jwtService.generateToken(other.getDoi())))
                .andExpect(status().isNotFound());
        mockMvc.perform(get("/analyses/{id}/guidance", completed)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer manipulated-token"))
                .andExpect(status().isUnauthorized());
        mockMvc.perform(get("/admin/protection-guides")).andExpect(status().isUnauthorized());

        fixtures().replaceResultForNegativeCase(completed,
                objectMapper.readTree("{\"schemaVersion\":\"analysis-result/9.0\"}"));
        mockMvc.perform(get("/analyses/{id}/guidance", completed)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + ownerToken))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("GUIDANCE_UNSUPPORTED_RESULT_VERSION"));
    }

    @Test
    void incompleteCatalogFailsAtomicallyWhileAnAnalysisWithoutOptionsReturnsEmptyModalities() throws Exception {
        User admin = admin();
        String token = jwtService.generateToken(admin.getDoi());
        UUID withOptions = completedAnalysis(admin, resultJson());
        jdbc.update("""
                update "USR_IDENTIPAT_IA"."TC_GUIA_PROTECCION"
                set "VC_ESTADO"='RETIRED', "DT_FECHA_RETIRO"=current_timestamp,
                    "VC_USR_UPD"=?, "DT_FECHA_UPD"=current_timestamp, "VC_HOST_UPD"=?
                where "VC_TIPO_PROTECCION"='UTILITY_MODEL' and "VC_ESTADO"='ACTIVE'
                """, fixtures().admin().actor(), fixtures().admin().host());

        mockMvc.perform(get("/analyses/{id}/guidance", withOptions)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + token))
                .andExpect(status().isInternalServerError())
                .andExpect(jsonPath("$.code").value("GUIDANCE_CATALOG_INCOMPLETE"));

        JsonNode empty = objectMapper.readTree("""
                {"schemaVersion":"analysis-result/2.0","summary":"Resumen.","protectionOptions":[],
                 "patentScreening":{"applicable":false,
                    "article15":{"assessment":"NO_POTENTIAL_MATCH","rationale":"Sin coincidencias.","matches":[]},
                    "article20":{"assessment":"NO_POTENTIAL_MATCH","rationale":"Sin coincidencias.","matches":[]}},
                 "geneticResourceAccess":{"assessment":"NOT_INDICATED","rationale":"No indicado.","missingInformation":[]},
                 "observations":[],"warnings":[]}
                """);
        UUID withoutOptions = completedAnalysis(admin, empty);
        mockMvc.perform(get("/analyses/{id}/guidance", withoutOptions)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.modalities").isEmpty());
    }

    @Test
    void historicalV1UsesOnlyExplicitSupportedProtectionOptions() throws Exception {
        User admin = admin();
        String token = jwtService.generateToken(admin.getDoi());
        JsonNode historical = objectMapper.readTree("""
                {"schemaVersion":"analysis-result/1.0","summary":"Resumen histórico",
                 "patentabilityAssessment":{"outcome":"INSUFFICIENT_INFORMATION","rationale":"Faltan datos."},
                 "protectionOptions":[{"type":"COPYRIGHT","applicability":"POSSIBLE","rationale":"Expresión original."}],
                 "observations":[],"warnings":[]}
                """);
        UUID analysisId = completedAnalysis(admin, historical);

        mockMvc.perform(get("/analyses/{id}/guidance", analysisId)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.modalities[0].protectionType").value("COPYRIGHT"))
                .andExpect(jsonPath("$.modalities[0].applicability").value("POSSIBLE"))
                .andExpect(jsonPath("$.modalities[0].nextSteps.contentHtml").isNotEmpty());
    }

    @Test
    void historicalV1WithOtherProtectionTypeIsRejectedAsUnsupported() throws Exception {
        User admin = admin();
        String token = jwtService.generateToken(admin.getDoi());
        JsonNode historical = objectMapper.readTree("""
                {"schemaVersion":"analysis-result/1.0","summary":"Resumen histórico",
                 "patentabilityAssessment":{"outcome":"INSUFFICIENT_INFORMATION","rationale":"Faltan datos."},
                 "protectionOptions":[{"type":"OTHER","applicability":"POSSIBLE","rationale":"Otra vía."}],
                 "observations":[],"warnings":[]}
                """);
        UUID analysisId = completedAnalysis(admin, historical);

        mockMvc.perform(get("/analyses/{id}/guidance", analysisId)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + token))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("GUIDANCE_UNSUPPORTED_RESULT_VERSION"));
    }

    @Test
    void concurrentCreationAndActivationAreSerializedPerModality() throws Exception {
        User admin = admin();
        var authentication = authentication(admin);
        var request = new ProtectionGuideCreateRequest(ProtectionType.TRADE_SECRET,
                "Protege información confidencial bajo medidas razonables de reserva y control.",
                "<p>Contenido administrado seguro.</p>");
        long nextVersion = fixtures().nextGuideVersion("TRADE_SECRET");
        CountDownLatch createStart = new CountDownLatch(1);
        UUID first;
        UUID second;
        try (var pool = Executors.newFixedThreadPool(2)) {
            var a = pool.submit(() -> { createStart.await(); return guideService.create(request, authentication,
                    com.mnk.identipatia.audit.AuditContext.admin(admin.getUserId(), "127.0.0.1")); });
            var b = pool.submit(() -> { createStart.await(); return guideService.create(request, authentication,
                    com.mnk.identipatia.audit.AuditContext.admin(admin.getUserId(), "127.0.0.1")); });
            createStart.countDown();
            var firstResponse = a.get();
            var secondResponse = b.get();
            assertThat(List.of(firstResponse.version(), secondResponse.version()))
                    .containsExactlyInAnyOrder(nextVersion, nextVersion + 1);
            first = firstResponse.guideId();
            second = secondResponse.guideId();
        }

        CountDownLatch activateStart = new CountDownLatch(1);
        try (var pool = Executors.newFixedThreadPool(2)) {
            var a = pool.submit(() -> { activateStart.await(); return guideService.activate(first, authentication,
                    com.mnk.identipatia.audit.AuditContext.admin(admin.getUserId(), "127.0.0.1")); });
            var b = pool.submit(() -> { activateStart.await(); return guideService.activate(second, authentication,
                    com.mnk.identipatia.audit.AuditContext.admin(admin.getUserId(), "127.0.0.1")); });
            activateStart.countDown();
            a.get();
            b.get();
        }
        assertThat(jdbc.queryForObject("""
                select count(*) from "USR_IDENTIPAT_IA"."TC_GUIA_PROTECCION"
                where "VC_TIPO_PROTECCION"='TRADE_SECRET' and "VC_ESTADO"='ACTIVE'
                """, Integer.class)).isEqualTo(1);
    }

    private User admin() {
        User user = new User();
        user.setDoi("F18-" + UUID.randomUUID());
        user.setDoiType("DNI");
        user.setUserType("ADMIN");
        user.setStatus("A");
        user.setPassword("unused-for-direct-jwt-test");
        return userRepository.saveAndFlush(fixtures().inserted(user));
    }

    private UsernamePasswordAuthenticationToken authentication(User admin) {
        return new UsernamePasswordAuthenticationToken(admin.getDoi(), null,
                List.of(new SimpleGrantedAuthority("ROLE_ADMIN")));
    }

    private UUID analysis(User owner, AnalysisStatus status) {
        Instant now = Instant.now();
        Analysis analysis = new Analysis();
        analysis.setAnalysisId(UUID.randomUUID());
        analysis.setUserId(owner.getUserId());
        analysis.setInputType(AnalysisInputType.TEXT);
        analysis.setStatus(status);
        analysis.setCreatedAt(now);
        analysis.setUpdatedAt(now);
        if (status == AnalysisStatus.FAILED) {
            analysis.setFailedAt(now);
            analysis.setFailureCode("WORKER_PROCESSING_ERROR");
        }
        return analysisRepository.saveAndFlush(fixtures().inserted(analysis)).getAnalysisId();
    }

    private UUID completedAnalysis(User owner, JsonNode json) {
        UUID id = analysis(owner, AnalysisStatus.RECEIVED);
        Instant now = Instant.now();
        Analysis analysis = analysisRepository.findById(id).orElseThrow();
        analysis.setStatus(AnalysisStatus.COMPLETED);
        analysis.setCompletedAt(now);
        analysis.setUpdatedAt(now);
        analysisRepository.saveAndFlush(fixtures().updatedByProcess(analysis,
                com.mnk.identipatia.audit.TechnicalActor.ANALYSIS_WORKER));
        StoredAnalysisResult stored = new StoredAnalysisResult();
        stored.setAnalysisId(id);
        stored.setSchemaVersion(json.path("schemaVersion").asText());
        stored.setResultJson(json);
        stored.setCreatedAt(now);
        resultRepository.saveAndFlush(fixtures().processed(stored));
        return id;
    }

    private JsonNode resultJson() throws Exception {
        return objectMapper.readTree("""
                {"schemaVersion":"analysis-result/2.0","summary":"Resumen.",
                 "protectionOptions":[
                   {"type":"UTILITY_MODEL","applicability":"LIKELY","protectedSubjectMatter":"Mejora funcional.",
                    "rationale":"Existe relación.","legalBasis":[{"instrument":"DECISION_486","articles":["81"]}]},
                   {"type":"INVENTION_PATENT","applicability":"UNLIKELY","protectedSubjectMatter":"Solución técnica.",
                    "rationale":"Relación limitada.","legalBasis":[{"instrument":"DECISION_486","articles":["14"]}]}
                 ],
                 "patentScreening":{"applicable":false,
                    "article15":{"assessment":"NO_POTENTIAL_MATCH","rationale":"Sin coincidencias.","matches":[]},
                    "article20":{"assessment":"NO_POTENTIAL_MATCH","rationale":"Sin coincidencias.","matches":[]}},
                 "geneticResourceAccess":{"assessment":"NOT_INDICATED","rationale":"No indicado.","missingInformation":[]},
                 "observations":[],"warnings":[]}
                """);
    }
}
