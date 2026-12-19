package com.mnk.identipatia.guidance;

import com.mnk.identipatia.analysis.result.v2.ProtectionType;
import com.mnk.identipatia.guidance.service.ProtectionGuideContentHasher;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.testcontainers.containers.PostgreSQLContainer;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class GuidanceSeedMigrationTest {
    @Test
    void v17PublishesUpdatedPatentGuidesAsNewVersionsWithValidHashes() throws Exception {
        try (PostgreSQLContainer<?> postgres = new PostgreSQLContainer<>("postgres:16")
                .withDatabaseName("identipat_guidance_seed_migration_test")) {
            postgres.start();
            Flyway.configure().dataSource(postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword())
                    .locations("classpath:db/migration").target("17").load().migrate();

            Map<String, List<GuideVersion>> guidesByType = new LinkedHashMap<>();
            try (var connection = DriverManager.getConnection(postgres.getJdbcUrl(), postgres.getUsername(),
                    postgres.getPassword())) {
                try (var statement = connection.createStatement();
                        var rows = statement.executeQuery("""
                            select guide.protection_type, guide.version, guide.status, guide.short_description,
                                   guide.next_steps_content_html, guide.content_sha256, counter.next_version
                            from protection_guides guide
                            join protection_guide_version_counters counter using (protection_type)
                            where guide.protection_type in ('INVENTION_PATENT', 'UTILITY_MODEL')
                            order by guide.protection_type, guide.version
                            """)) {
                    while (rows.next()) {
                        guidesByType.computeIfAbsent(rows.getString("protection_type"), ignored -> new ArrayList<>())
                                .add(new GuideVersion(rows.getLong("version"), rows.getString("status"),
                                        rows.getString("short_description"),
                                        rows.getString("next_steps_content_html"), rows.getString("content_sha256"),
                                        rows.getLong("next_version")));
                    }
                }

                assertThat(count(connection, "select count(*) from protection_guides where status='ACTIVE'"))
                        .isEqualTo(7L);
                assertThat(count(connection, "select count(*) from protection_guides")).isEqualTo(9L);
                assertThat(count(connection,
                        "select count(*) from flyway_schema_history where version='17' and success"))
                        .isEqualTo(1L);
            }

            ProtectionGuideContentHasher hasher = new ProtectionGuideContentHasher();
            assertPublishedVersions(guidesByType, "INVENTION_PATENT",
                    "Protege nuevas invenciones que resuelven problemas técnicos mediante una solución no evidente.",
                    hasher);
            assertPublishedVersions(guidesByType, "UTILITY_MODEL",
                    "Protege mejoras en la forma o disposición de nuevos productos que aportan una ventaja técnica.",
                    hasher);
        }
    }

    private static void assertPublishedVersions(Map<String, List<GuideVersion>> guidesByType, String type,
            String expectedDescription, ProtectionGuideContentHasher hasher) {
        List<GuideVersion> versions = guidesByType.get(type);
        assertThat(versions).hasSize(2);
        assertThat(versions).allSatisfy(guide -> assertThat(guide.contentSha256())
                .isEqualTo(hasher.sha256(ProtectionType.valueOf(type), guide.shortDescription(),
                        guide.contentHtml())));
        assertThat(versions.get(0).version()).isEqualTo(1);
        assertThat(versions.get(0).status()).isEqualTo("RETIRED");
        assertThat(versions.get(1).version()).isEqualTo(2);
        assertThat(versions.get(1).status()).isEqualTo("ACTIVE");
        assertThat(versions.get(1).shortDescription()).isEqualTo(expectedDescription);
        assertThat(versions.get(1).nextVersion()).isEqualTo(3);
    }

    private static long count(Connection connection, String query) throws SQLException {
        try (var statement = connection.createStatement();
                var result = statement.executeQuery(query)) {
            result.next();
            return result.getLong(1);
        }
    }

    private record GuideVersion(long version, String status, String shortDescription, String contentHtml,
            String contentSha256, long nextVersion) {
    }
}
