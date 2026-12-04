package com.mnk.identipatia.analysis;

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
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.http.HttpHeaders;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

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
@Testcontainers
class ImageAnalysisDisabledIntegrationTest {
    @Container
    @ServiceConnection
    static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:16")
            .withDatabaseName("identipat_image_disabled_test");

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
        users.saveAndFlush(admin);

        // A preexisting analysis/input makes the delta assertion independent of empty tables.
        UUID previousId = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO analyses (analysis_id, user_id, input_type, status, created_at, updated_at)
                VALUES (?, ?, 'TEXT', 'RECEIVED', now(), now())
                """, previousId, admin.getUserId());
        jdbc.update("""
                INSERT INTO analysis_inputs (analysis_id, source_metadata, created_at)
                VALUES (?, '{}'::jsonb, now())
                """, previousId);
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
        return new Counts(count("analyses"), count("analysis_inputs"),
                count("analysis_image_documents"), count("analysis_admissions"),
                count("analysis_idempotency_keys"));
    }

    private long count(String table) {
        // Names are literals chosen above, never request data.
        return jdbc.queryForObject("SELECT COUNT(*) FROM " + table, Long.class);
    }

    private record Counts(long analyses, long inputs, long images, long admissions, long idempotency) {
    }
}
