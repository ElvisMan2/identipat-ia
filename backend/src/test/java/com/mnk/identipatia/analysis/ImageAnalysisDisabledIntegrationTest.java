package com.mnk.identipatia.analysis;

import com.mnk.identipatia.provisioning.e.EIsolatedDatabase;
import com.mnk.identipatia.provisioning.e.EV18Fixtures;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.junit.jupiter.api.AfterEach;

import com.mnk.identipatia.ai.GenerativeAiProvider;
import com.mnk.identipatia.analysis.service.ImagePreparationPort;
import com.mnk.identipatia.model.User;
import com.mnk.identipatia.repository.UserRepository;
import com.mnk.identipatia.service.JwtService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.http.HttpHeaders;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;

import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.reset;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest(properties = {
        "app.ai.enabled=true",
        "app.ai.provider=openai",
        "app.ai.openai.api-key=test-key-never-sent",
        "app.ai.openai.model=test-model",
        "app.analysis.worker-enabled=false",
        "app.analysis.admission.enabled=true",
        "app.analysis.image.enabled=false"
})
@AutoConfigureMockMvc
@ActiveProfiles("test")
@org.junit.jupiter.api.parallel.ResourceLock("IDENTIPAT_E_PORT")
@org.junit.jupiter.api.parallel.Execution(org.junit.jupiter.api.parallel.ExecutionMode.SAME_THREAD)
@org.springframework.test.annotation.DirtiesContext(classMode = org.springframework.test.annotation.DirtiesContext.ClassMode.AFTER_EACH_TEST_METHOD)
class ImageAnalysisDisabledIntegrationTest {
    private static EIsolatedDatabase database;
    private static final java.util.concurrent.atomic.AtomicInteger SCENARIO =
            new java.util.concurrent.atomic.AtomicInteger();

    @DynamicPropertySource
    static void provision(DynamicPropertyRegistry registry) throws Exception {
        database = EIsolatedDatabase.open("image_disabled_" + SCENARIO.incrementAndGet());
        database.register(registry);
    }

    @AfterEach
    void closeDatabase() {
        if (database != null) { database.close(); database = null; }
    }

    private EV18Fixtures fixtures() { return new EV18Fixtures(database); }

    @Autowired MockMvc mvc;
    @Autowired JdbcTemplate jdbc;
    @Autowired UserRepository users;
    @Autowired JwtService jwt;

    @MockBean GenerativeAiProvider provider;
    @MockBean ImagePreparationPort preparation;

    @Test
    void disabledFlagReturns503WithoutAnyWritesOrDependencyCalls() throws Exception {
        User admin = new User();
        admin.setDoi("IMG-DISABLED-" + UUID.randomUUID());
        admin.setDoiType("DNI");
        admin.setUserType("ADMIN");
        admin.setStatus("A");
        admin.setPassword("unused-test-password");
        users.saveAndFlush(fixtures().inserted(admin));

        // A preexisting analysis/input makes the delta assertion independent of empty tables.
        UUID previousId = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO "USR_IDENTIPAT_IA"."TT_ANALISIS"
                ("UU_ID_ANALISIS", "NU_ID_USUARIO", "VC_TIPO_ENTRADA", "VC_ESTADO",
                 "DT_FECHA_INS", "DT_ULTIMO_CAMBIO", "VC_USR_INS", "VC_HOST_INS")
                VALUES (?, ?, 'TEXT', 'RECEIVED', now(), now(), ?, ?)
                """, previousId, admin.getUserId(), fixtures().admin().actor(), fixtures().admin().host());
        jdbc.update("""
                INSERT INTO "USR_IDENTIPAT_IA"."TT_ENTRADA_ANALISIS"
                ("UU_ID_ANALISIS", "JS_METADATA_ORIGEN", "DT_FECHA_INS", "VC_USR_INS", "VC_HOST_INS")
                VALUES (?, '{}'::jsonb, now(), ?, ?)
                """, previousId, fixtures().admin().actor(), fixtures().admin().host());
        Counts before = counts();
        reset(provider, preparation);

        byte[] png = {(byte) 0x89, 'P', 'N', 'G', 13, 10, 26, 10, 1};
        mvc.perform(multipart("/analyses/image")
                        .file(new MockMultipartFile("file", "synthetic.png", "image/png", png))
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + jwt.generateToken(admin.getDoi()))
                        .header("Idempotency-Key", UUID.randomUUID().toString()))
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.code").value("IMAGE_ANALYSIS_UNAVAILABLE"));

        assertThat(counts()).isEqualTo(before);
        verifyNoInteractions(preparation, provider);
    }

    private Counts counts() {
        return new Counts(count("TT_ANALISIS"), count("TT_ENTRADA_ANALISIS"),
                count("TT_DOCUMENTO_IMAGEN_ANALISIS"), count("TT_ADMISION_ANALISIS"),
                count("TE_IDEMPOTENCIA_ANALISIS"));
    }

    private long count(String table) {
        if (!java.util.Set.of("TT_ANALISIS", "TT_ENTRADA_ANALISIS", "TT_DOCUMENTO_IMAGEN_ANALISIS",
                "TT_ADMISION_ANALISIS", "TE_IDEMPOTENCIA_ANALISIS").contains(table))
            throw new IllegalArgumentException("Unexpected fixture table");
        return jdbc.queryForObject("SELECT COUNT(*) FROM \"USR_IDENTIPAT_IA\".\"" + table + "\"", Long.class);
    }

    private record Counts(long analyses, long inputs, long images, long admissions, long idempotency) {
    }
}
