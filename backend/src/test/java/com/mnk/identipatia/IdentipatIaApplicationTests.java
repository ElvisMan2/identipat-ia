package com.mnk.identipatia;

import com.mnk.identipatia.provisioning.e.EIsolatedDatabase;
import com.mnk.identipatia.provisioning.e.EV18Fixtures;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.junit.jupiter.api.AfterAll;

import com.mnk.identipatia.dto.StandardUserRegistrationRequest;
import com.mnk.identipatia.dto.LegalAcceptanceRequest;
import com.mnk.identipatia.legal.repository.LegalDocumentHistoryRepository;
import com.mnk.identipatia.legal.repository.LegalDocumentRepository;
import com.mnk.identipatia.model.User;
import com.mnk.identipatia.repository.UserRepository;
import com.mnk.identipatia.service.UserService;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.core.env.Environment;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

import javax.sql.DataSource;
import java.sql.Connection;
import java.sql.SQLException;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@org.junit.jupiter.api.parallel.ResourceLock("IDENTIPAT_E_PORT")
class IdentipatIaApplicationTests {

    private static EIsolatedDatabase database;

    @DynamicPropertySource
    static void provision(DynamicPropertyRegistry registry) throws Exception {
        database = EIsolatedDatabase.open("application");
        database.register(registry);
    }

    @AfterAll
    static void closeDatabase() { if (database != null) database.close(); }

    private EV18Fixtures fixtures() { return new EV18Fixtures(database); }

    @Autowired
    private UserService userService;

    @Autowired
    private UserRepository userRepository;

    @Autowired
    private LegalDocumentRepository legalDocumentRepository;

    @Autowired
    private LegalDocumentHistoryRepository legalDocumentHistoryRepository;

    @Autowired
    private Environment environment;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private DataSource dataSource;

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @Test
    void contextLoads() {
    }

    @Test
    void d4ProvisionedV18CatalogAndHistoryAreVisibleAndHibernateValidates() {
        Integer usersTableCount = jdbcTemplate.queryForObject("""
                SELECT COUNT(*)
                FROM information_schema.tables
                WHERE table_schema = 'USR_IDENTIPAT_IA' AND table_name = 'TM_USUARIO'
                """, Integer.class);
        Integer historyTableCount = jdbcTemplate.queryForObject("""
                SELECT COUNT(*)
                FROM information_schema.tables
                WHERE table_schema = 'public' AND table_name = 'flyway_schema_history'
                """, Integer.class);
        Integer sessionTableCount = jdbcTemplate.queryForObject("""
                SELECT COUNT(*) FROM information_schema.tables
                WHERE table_schema = 'USR_IDENTIPAT_IA' AND table_name = 'TE_SESION_ESTANDAR'
                """, Integer.class);
        Integer consentTableCount = jdbcTemplate.queryForObject("""
                SELECT COUNT(*) FROM information_schema.tables
                WHERE table_schema = 'USR_IDENTIPAT_IA' AND table_name = 'TH_EVENTO_CONSENTIMIENTO'
                """, Integer.class);
        Map<String, Object> migration = jdbcTemplate.queryForMap("""
                SELECT installed_rank, version, description, type, success
                FROM public.flyway_schema_history
                WHERE version = '1'
                """);

        assertEquals(1, usersTableCount);
        assertEquals(1, historyTableCount);
        assertEquals(1, sessionTableCount);
        assertEquals(1, consentTableCount);
        assertEquals(1, jdbcTemplate.queryForObject("""
                SELECT COUNT(*) FROM information_schema.tables
                WHERE table_schema = 'USR_IDENTIPAT_IA' AND table_name = 'TT_ANALISIS'
                """, Integer.class));
        assertEquals(1, jdbcTemplate.queryForObject("""
                SELECT COUNT(*) FROM information_schema.tables
                WHERE table_schema = 'USR_IDENTIPAT_IA' AND table_name = 'TT_ENTRADA_ANALISIS'
                """, Integer.class));
        assertEquals(1, jdbcTemplate.queryForObject("""
                SELECT COUNT(*) FROM information_schema.tables
                WHERE table_schema = 'USR_IDENTIPAT_IA' AND table_name = 'TT_DOCUMENTO_PDF_ANALISIS'
                """, Integer.class));
        assertEquals(1, jdbcTemplate.queryForObject("""
                SELECT COUNT(*) FROM information_schema.tables
                WHERE table_schema = 'USR_IDENTIPAT_IA' AND table_name = 'TE_INVOCACION_IA'
                """, Integer.class));
        assertEquals(1, jdbcTemplate.queryForObject("""
                SELECT COUNT(*) FROM information_schema.tables
                WHERE table_schema = 'USR_IDENTIPAT_IA' AND table_name = 'TT_RESULTADO_ANALISIS'
                """, Integer.class));
        assertEquals(1, migration.get("installed_rank"));
        assertEquals("1", migration.get("version"));
        assertEquals("baseline schema", migration.get("description"));
        assertEquals("SQL", migration.get("type"));
        assertEquals(true, migration.get("success"));
        assertEquals(1, jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM public.flyway_schema_history WHERE version = '2' AND success", Integer.class));
        assertEquals(1, jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM public.flyway_schema_history WHERE version = '3' AND success", Integer.class));
        assertEquals(1, jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM public.flyway_schema_history WHERE version = '4' AND success", Integer.class));
        assertEquals(1, jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM public.flyway_schema_history WHERE version = '5' AND success", Integer.class));
        assertEquals(1, jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM \"USR_IDENTIPAT_IA\".\"TG_AVISO_REPORTE\" WHERE \"VC_ESTADO\" = 'ACTIVE'", Integer.class));
        assertEquals(1, jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM information_schema.tables WHERE table_schema = 'USR_IDENTIPAT_IA' AND table_name = 'TT_CONTEXTO_REPORTE'",
                Integer.class));
        assertEquals(0, jdbcTemplate.queryForObject("""
                SELECT COUNT(*) FROM information_schema.columns
                WHERE table_schema = 'USR_IDENTIPAT_IA' AND table_name = 'TM_USUARIO' AND column_name = 'phone'
                """, Integer.class));
        assertEquals(1, jdbcTemplate.queryForObject("""
                SELECT COUNT(*) FROM information_schema.columns
                WHERE table_schema = 'USR_IDENTIPAT_IA' AND table_name = 'TM_USUARIO' AND column_name = 'VC_CELULAR'
                """, Integer.class));
        assertEquals(1, jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM public.flyway_schema_history WHERE version = '13' AND success", Integer.class));
        assertEquals(1, jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM public.flyway_schema_history WHERE version = '15' AND success", Integer.class));
        assertEquals(1, jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM public.flyway_schema_history WHERE version = '17' AND success", Integer.class));
        assertEquals(1, jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM public.flyway_schema_history WHERE version = '18' AND success", Integer.class));
        assertEquals("validate", environment.getRequiredProperty("spring.jpa.hibernate.ddl-auto"));
        assertFalse(environment.getRequiredProperty("spring.flyway.baseline-on-migrate", Boolean.class));
    }

    @Test
    void integrationDatasourceUsesApprovedLocalTlsPort() throws SQLException {
        String jdbcUrl;
        try (Connection connection = dataSource.getConnection()) {
            jdbcUrl = connection.getMetaData().getURL();
        }

        assertTrue(jdbcUrl.contains(database.target().host()));
        assertTrue(jdbcUrl.contains(":" + database.target().port() + "/"));
        assertTrue(jdbcUrl.contains("sslmode=verify-full"));
    }

    @Test
    void testProfileProvidesDeterministicJwtConfiguration() {
        assertTrue(List.of(environment.getActiveProfiles()).contains("test"));
        assertEquals("identipat-test-secret-key-only-for-automated-tests",
                environment.getRequiredProperty("app.jwt.secret"));
        assertEquals(3600000L,
                environment.getRequiredProperty("app.jwt.expiration-ms", Long.class));
        assertTrue(environment.getRequiredProperty("springdoc.api-docs.enabled", Boolean.class));
        assertTrue(environment.getRequiredProperty("springdoc.swagger-ui.enabled", Boolean.class));
    }

    @Test
    void openApiDocumentationExposesTheCurrentContractWithoutPublicSensitiveSchemas() throws Exception {
        MvcResult result = mockMvc.perform(get("/v3/api-docs"))
                .andExpect(status().isOk())
                .andExpect(content().contentTypeCompatibleWith("application/json"))
                .andReturn();

        JsonNode api = objectMapper.readTree(result.getResponse().getContentAsString());
        assertThat(api.path("openapi").asText()).startsWith("3.");
        assertThat(api.at("/paths/~1users~1identify/post").isMissingNode()).isFalse();
        assertThat(api.at("/paths/~1users/post").isMissingNode()).isFalse();
        assertThat(api.at("/paths/~1users~1login/post").isMissingNode()).isFalse();
        assertThat(api.at("/paths/~1users/get").isMissingNode()).isFalse();
        assertThat(api.at("/paths/~1users~1export/get").isMissingNode()).isFalse();
        assertThat(api.at("/paths/~1users~1{userId}/delete").isMissingNode()).isFalse();
        assertThat(api.at("/paths/~1standard-session~1csrf/get").isMissingNode()).isFalse();
        assertThat(api.at("/paths/~1standard-sessions/post").isMissingNode()).isFalse();
        assertThat(api.at("/paths/~1standard-session/get").isMissingNode()).isFalse();
        assertThat(api.at("/paths/~1standard-session~1consent/post").isMissingNode()).isFalse();
        assertThat(api.at("/paths/~1standard-session/delete").isMissingNode()).isFalse();
        assertThat(api.at("/paths/~1analyses~1text/post").isMissingNode()).isFalse();
        assertThat(api.at("/paths/~1analyses~1{analysisId}/get").isMissingNode()).isFalse();
        assertThat(api.at("/paths/~1analyses~1{analysisId}~1report/get").isMissingNode()).isFalse();
        assertThat(api.at("/paths/~1analyses~1{analysisId}~1report.pdf/get").isMissingNode()).isFalse();
        assertThat(api.at("/paths/~1analyses~1{analysisId}~1guidance/get").isMissingNode()).isFalse();
        assertThat(api.at("/paths/~1analyses~1{analysisId}~1guidance~1{protectionType}~1view/post")
                .isMissingNode()).isFalse();
        assertThat(api.at("/paths/~1admin~1report-disclaimers/get").isMissingNode()).isFalse();
        assertThat(api.at("/paths/~1admin~1protection-guides/get").isMissingNode()).isFalse();
        assertThat(api.at("/paths/~1admin~1protection-guides/post").isMissingNode()).isFalse();
        assertThat(api.at("/paths/~1admin~1protection-guides~1active~1{protectionType}/get").isMissingNode())
                .isFalse();
        assertThat(api.at("/paths/~1admin~1protection-guides~1active~1{protectionType}~1draft/post")
                .isMissingNode()).isFalse();
        assertThat(api.at("/paths/~1admin~1protection-guides~1{guideId}/put").isMissingNode()).isFalse();
        assertThat(api.at("/paths/~1admin~1protection-guides~1{guideId}~1activate/post").isMissingNode())
                .isFalse();
        assertThat(api.at("/paths/~1admin~1analyses/get").isMissingNode()).isFalse();
        assertThat(api.at("/paths/~1admin~1analyses~1export.csv/get").isMissingNode()).isFalse();

        assertThat(api.at("/paths/~1users~1identify/post/security").isMissingNode()).isTrue();
        assertThat(api.at("/paths/~1users/post/security").isMissingNode()).isTrue();
        assertThat(api.at("/paths/~1users~1login/post/security").isMissingNode()).isTrue();
        assertThat(api.at("/paths/~1users/get/security/0/bearerAuth").isMissingNode()).isFalse();
        assertThat(api.at("/paths/~1users/get/responses/200/content/application~1json/schema/$ref").asText())
                .endsWith("/PagedResponseUserDTO");
        assertThat(api.at("/components/schemas/PagedResponseUserDTO/properties/content/items/$ref").asText())
                .contains("UserDTO");
        assertThat(api.at("/paths/~1users/get/responses/400").isMissingNode()).isFalse();
        JsonNode listingParameters = api.at("/paths/~1users/get/parameters");
        assertThat(listingParameters).extracting(parameter -> parameter.path("name").asText())
                .containsExactlyInAnyOrder("page", "size", "search", "userType", "status", "doiType", "sort");
        assertThat(api.at("/paths/~1admin~1analyses/get/security/0/bearerAuth").isMissingNode()).isFalse();
        assertThat(api.at("/paths/~1admin~1analyses/get/responses/200/content/application~1json/schema/$ref")
                .asText()).endsWith("/PagedResponseOperationalAnalysisListItem");
        assertThat(api.at("/components/schemas/PagedResponseOperationalAnalysisListItem/properties/content/items/$ref")
                .asText()).contains("OperationalAnalysisListItem");
        JsonNode analysisListingParameters = api.at("/paths/~1admin~1analyses/get/parameters");
        assertThat(analysisListingParameters).extracting(parameter -> parameter.path("name").asText())
                .containsExactlyInAnyOrder(
                        "page", "size", "search", "from", "to", "status", "origin", "inputType", "sort");
        assertThat(api.at("/paths/~1admin~1analyses/get/responses/400").isMissingNode()).isFalse();
        assertThat(api.at("/paths/~1admin~1analyses/get/responses/401").isMissingNode()).isFalse();
        assertThat(api.at("/paths/~1admin~1analyses/get/responses/403").isMissingNode()).isFalse();
        assertThat(api.at("/paths/~1admin~1analyses/get/responses/500").isMissingNode()).isFalse();
        assertThat(api.at("/paths/~1admin~1analyses~1export.csv/get/security/0/bearerAuth")
                .isMissingNode()).isFalse();
        JsonNode analysisExportParameters = api.at(
                "/paths/~1admin~1analyses~1export.csv/get/parameters");
        assertThat(analysisExportParameters).extracting(parameter -> parameter.path("name").asText())
                .containsExactlyInAnyOrder(
                        "search", "from", "to", "status", "origin", "inputType", "sort");
        assertThat(api.at("/paths/~1admin~1analyses~1export.csv/get/responses/200/content/text~1csv/schema/type")
                .asText()).isEqualTo("string");
        assertThat(api.at("/paths/~1admin~1analyses~1export.csv/get/responses/200/headers/Content-Disposition")
                .isMissingNode()).isFalse();
        assertThat(api.at("/paths/~1admin~1analyses~1export.csv/get/responses/200/headers/Cache-Control")
                .isMissingNode()).isFalse();
        assertThat(api.at("/paths/~1admin~1analyses~1export.csv/get/responses/400").isMissingNode()).isFalse();
        assertThat(api.at("/paths/~1admin~1analyses~1export.csv/get/responses/401").isMissingNode()).isFalse();
        assertThat(api.at("/paths/~1admin~1analyses~1export.csv/get/responses/403").isMissingNode()).isFalse();
        assertThat(api.at("/paths/~1admin~1analyses~1export.csv/get/responses/500").isMissingNode()).isFalse();
        assertThat(api.at("/paths/~1users~1export/get/security/0/bearerAuth").isMissingNode()).isFalse();
        assertThat(api.at("/paths/~1users~1export/get/responses/200/content/text~1csv/schema/type").asText())
                .isEqualTo("string");
        assertThat(api.at("/paths/~1users~1export/get/responses/400").isMissingNode()).isFalse();
        assertThat(api.at("/paths/~1users~1export/get/responses/401").isMissingNode()).isFalse();
        assertThat(api.at("/paths/~1users~1export/get/responses/403").isMissingNode()).isFalse();
        JsonNode exportParameters = api.at("/paths/~1users~1export/get/parameters");
        assertThat(exportParameters).extracting(parameter -> parameter.path("name").asText())
                .containsExactlyInAnyOrder("search", "userType", "status", "doiType", "sort");
        assertThat(api.at("/paths/~1users~1{userId}/get/security/0/bearerAuth").isMissingNode()).isFalse();
        assertThat(api.at("/paths/~1users~1doi~1{doi}/get/security/0/bearerAuth").isMissingNode()).isFalse();
        assertThat(api.at("/paths/~1users~1admin~1{userId}/put/security/0/bearerAuth").isMissingNode()).isFalse();

        assertThat(api.at("/components/securitySchemes/bearerAuth/type").asText()).isEqualTo("http");
        assertThat(api.at("/components/securitySchemes/bearerAuth/scheme").asText()).isEqualTo("bearer");
        assertThat(api.at("/components/securitySchemes/bearerAuth/bearerFormat").asText()).isEqualTo("JWT");
        assertThat(api.at("/components/securitySchemes/standardSession/type").asText()).isEqualTo("apiKey");
        assertThat(api.at("/components/securitySchemes/standardSession/in").asText()).isEqualTo("cookie");
        assertThat(api.at("/components/securitySchemes/standardSession/name").asText())
                .isEqualTo("IDENTIPAT_STANDARD_SESSION");
        JsonNode analysisPostSecurity = api.at("/paths/~1analyses~1text/post/security");
        assertThat(analysisPostSecurity).anySatisfy(requirement ->
                assertThat(requirement.has("standardSession")).isTrue());
        assertThat(analysisPostSecurity).anySatisfy(requirement ->
                assertThat(requirement.has("bearerAuth")).isTrue());
        JsonNode guidanceViewSecurity = api.at(
                "/paths/~1analyses~1{analysisId}~1guidance~1{protectionType}~1view/post/security");
        assertThat(guidanceViewSecurity).hasSize(1);
        assertThat(guidanceViewSecurity.path(0).has("standardSession")).isTrue();
        assertThat(guidanceViewSecurity.path(0).has("bearerAuth")).isFalse();

        JsonNode recognitionProperties = api.at("/components/schemas/DocumentRecognitionResponse/properties");
        assertThat(recognitionProperties.size()).isEqualTo(3);
        assertThat(recognitionProperties.has("registered")).isTrue();
        assertThat(recognitionProperties.has("passwordRequired")).isTrue();
        assertThat(recognitionProperties.has("active")).isTrue();

        JsonNode registrationProperties = api.at("/components/schemas/StandardUserRegistrationRequest/properties");
        assertThat(registrationProperties.has("userType")).isFalse();
        assertThat(registrationProperties.has("status")).isFalse();
        assertThat(registrationProperties.has("password")).isFalse();
        assertThat(registrationProperties.has("phone")).isFalse();
        assertThat(registrationProperties.has("mobilePhone")).isTrue();

        JsonNode userProperties = api.at("/components/schemas/UserDTO/properties");
        assertThat(userProperties.has("phone")).isFalse();
        assertThat(userProperties.has("mobilePhone")).isTrue();

        JsonNode reportProperties = api.at("/components/schemas/DiagnosticReport/properties");
        assertThat(reportProperties.has("patentScreening")).isTrue();
        assertThat(reportProperties.has("geneticResourceAccess")).isTrue();
        assertThat(reportProperties.has("traditionalKnowledgeAccess")).isTrue();
        JsonNode protectionProperties = api.at("/components/schemas/ProtectionPresentation/properties");
        assertThat(protectionProperties.has("patentScreening")).isFalse();
        assertThat(protectionProperties.has("geneticResourceAccess")).isFalse();
        assertThat(protectionProperties.has("traditionalKnowledgeAccess")).isFalse();
        JsonNode geneticProperties = api.at("/components/schemas/GeneticResourcePresentation/properties");
        assertThat(geneticProperties.has("placement")).isFalse();
        JsonNode traditionalProperties = api.at(
                "/components/schemas/TraditionalKnowledgePresentation/properties");
        assertThat(traditionalProperties.size()).isEqualTo(4);
        assertThat(traditionalProperties.has("assessment")).isTrue();
        assertThat(traditionalProperties.has("assessmentLabel")).isTrue();
        assertThat(traditionalProperties.has("rationale")).isTrue();
        assertThat(traditionalProperties.has("missingInformation")).isTrue();

        mockMvc.perform(get("/swagger-ui.html"))
                .andExpect(status().is3xxRedirection());
    }

    @Test
    @Transactional
    void standardRegistrationPersistsWithoutPassword() {
        String doi = "F03-" + UUID.randomUUID();
        StandardUserRegistrationRequest request = new StandardUserRegistrationRequest();
        request.setFirstName("Prueba");
        request.setPaternalLastName("Seguridad");
        request.setMaternalLastName("F03");
        request.setDoi(doi);
        request.setDoiType("DNI");
        request.setBirthDate(LocalDate.of(1990, 1, 1));
        request.setGender("FEMALE");
        request.setEmail("f03-" + UUID.randomUUID() + "@example.com");
        request.setMobilePhone("912345678");
        request.setProfession("Prueba");
        request.setLegalAcceptance(new LegalAcceptanceRequest(fixtures().currentLegalHash(), true));

        userService.registerStandard(request,
                com.mnk.identipatia.audit.AuditContext.registration("127.0.0.1"));

        User savedUser = userRepository.findByDoi(doi).orElseThrow();
        assertEquals("STANDARD", savedUser.getUserType());
        assertEquals("A", savedUser.getStatus());
        assertNull(savedUser.getPassword());
    }

    @Test
    @Transactional
    void databaseKeepsCurrentUniqueConstraintOnDoi() {
        String doi = "F05-" + UUID.randomUUID();
        User first = minimalUser(doi);
        User duplicate = minimalUser(doi);

        userRepository.saveAndFlush(fixtures().registered(first));

        assertThrows(DataIntegrityViolationException.class,
                () -> userRepository.saveAndFlush(fixtures().registered(duplicate)));
    }

    private static User minimalUser(String doi) {
        User user = new User();
        user.setDoi(doi);
        user.setStatus("A");
        return user;
    }

}
