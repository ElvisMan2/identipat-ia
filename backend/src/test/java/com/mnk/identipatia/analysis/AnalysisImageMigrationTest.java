package com.mnk.identipatia.analysis;

import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.testcontainers.containers.PostgreSQLContainer;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.util.HexFormat;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class AnalysisImageMigrationTest {
    private static final byte[] PDF = "%PDF-synthetic-only".getBytes(StandardCharsets.US_ASCII);
    private static final byte[] PNG = {(byte) 0x89, 'P', 'N', 'G', 13, 10, 26, 10, 1};

    @Test
    void upgradesPopulatedV15ToV16WithoutLosingHistoricalPdfOrConstraints() throws Exception {
        try (PostgreSQLContainer<?> postgres = new PostgreSQLContainer<>("postgres:16")
                .withDatabaseName("identipat_image_migration_test")) {
            postgres.start();
            var config = Flyway.configure().dataSource(postgres.getJdbcUrl(), postgres.getUsername(),
                    postgres.getPassword());
            config.target("15").load().migrate();

            try (Connection connection = DriverManager.getConnection(postgres.getJdbcUrl(),
                    postgres.getUsername(), postgres.getPassword())) {
                long userId = insertUser(connection);
                UUID textId = insertAnalysis(connection, userId, "TEXT");
                UUID pdfId = insertAnalysis(connection, userId, "PDF");
                UUID audioId = insertAnalysis(connection, userId, "AUDIO");
                insertInput(connection, textId, "{}", "historical text");
                String pdfHash = sha256(PDF);
                insertInput(connection, pdfId, "{\"mediaType\":\"application/pdf\",\"sizeBytes\":"
                        + PDF.length + ",\"sha256\":\"" + pdfHash + "\"}", null);
                insertInput(connection, audioId, "{}", "historical audio");
                insertPdf(connection, pdfId, pdfHash);
                insertAdmission(connection, userId, "PDF", pdfId);
                insertIdempotency(connection, userId, "PDF", pdfId);

                // A distinct Flyway migrate call upgrades the same populated database.
                config.target("16").load().migrate();
                assertThat(singleLong(connection,
                        "SELECT COUNT(*) FROM flyway_schema_history WHERE version = '16' AND success"))
                        .isEqualTo(1);
                assertThat(singleLong(connection,
                        "SELECT COUNT(*) FROM flyway_schema_history WHERE NOT success"))
                        .isZero();
                assertThat(singleString(connection,
                        "SELECT to_regclass('analysis_image_documents')::text"))
                        .isEqualTo("analysis_image_documents");
                assertThat(singleLong(connection, "SELECT COUNT(*) FROM analyses WHERE analysis_id IN ('"
                        + textId + "','" + pdfId + "','" + audioId + "')"))
                        .isEqualTo(3);
                assertThat(singleLong(connection,
                        "SELECT COUNT(*) FROM analysis_inputs WHERE analysis_id IN ('"
                                + textId + "','" + pdfId + "','" + audioId + "')"))
                        .isEqualTo(3);
                assertPdfPreserved(connection, pdfId, pdfHash);
                assertThat(singleLong(connection,
                        "SELECT COUNT(*) FROM analysis_admissions WHERE analysis_id = '" + pdfId + "'"))
                        .isEqualTo(1);
                assertThat(singleLong(connection,
                        "SELECT COUNT(*) FROM analysis_idempotency_keys WHERE analysis_id = '" + pdfId + "'"))
                        .isEqualTo(1);

                for (String name : new String[] {"ck_analyses_input_type",
                        "ck_analysis_admissions_input_type", "ck_analysis_idempotency_input_type"}) {
                    String definition = constraint(connection, name);
                    for (String type : new String[] {"TEXT", "PDF", "AUDIO", "IMAGE"}) {
                        assertThat(definition).contains(type);
                    }
                    assertThat(definition).doesNotContain("OTHER");
                }

                UUID imageId = null;
                for (String type : new String[] {"TEXT", "PDF", "AUDIO", "IMAGE"}) {
                    UUID id = insertAnalysis(connection, userId, type);
                    if ("IMAGE".equals(type)) {
                        imageId = id;
                    }
                    insertAdmission(connection, userId, type, null);
                    insertIdempotency(connection, userId, type, null);
                }
                assertThatThrownBy(() -> insertAnalysis(connection, userId, "OTHER"))
                        .isInstanceOf(SQLException.class);
                assertThatThrownBy(() -> insertAdmission(connection, userId, "OTHER", null))
                        .isInstanceOf(SQLException.class);
                assertThatThrownBy(() -> insertIdempotency(connection, userId, "OTHER", null))
                        .isInstanceOf(SQLException.class);

                UUID durableImageId = imageId;
                String imageHash = sha256(PNG);
                assertThatThrownBy(() -> insertImage(connection, durableImageId,
                        "image/webp", PNG.length, imageHash, 2, 3)).isInstanceOf(SQLException.class);
                assertThatThrownBy(() -> insertImage(connection, durableImageId,
                        "image/png", PNG.length + 1, imageHash, 2, 3)).isInstanceOf(SQLException.class);
                assertThatThrownBy(() -> insertImage(connection, durableImageId,
                        "image/png", PNG.length, "bad-hash", 2, 3)).isInstanceOf(SQLException.class);
                assertThatThrownBy(() -> insertImage(connection, durableImageId,
                        "image/png", PNG.length, imageHash, 0, 3)).isInstanceOf(SQLException.class);
                assertThatThrownBy(() -> insertImage(connection, durableImageId,
                        "image/png", PNG.length, imageHash, 2, 0)).isInstanceOf(SQLException.class);
                insertImage(connection, durableImageId, "image/png", PNG.length, imageHash, 2, 3);
                assertThat(singleLong(connection,
                        "SELECT octet_length(content) FROM analysis_image_documents WHERE analysis_id = '"
                                + durableImageId + "'"))
                        .isEqualTo(PNG.length);
            }
        }
    }

    private static long insertUser(Connection connection) throws SQLException {
        try (var statement = connection.prepareStatement(
                "INSERT INTO users (doi, status, user_type) VALUES (?, 'A', 'ADMIN') RETURNING user_id")) {
            statement.setString(1, "IMAGE-MIGRATION-" + UUID.randomUUID());
            try (var rows = statement.executeQuery()) {
                rows.next();
                return rows.getLong(1);
            }
        }
    }

    private static UUID insertAnalysis(Connection connection, long userId, String type) throws SQLException {
        UUID id = UUID.randomUUID();
        try (var statement = connection.prepareStatement("""
                INSERT INTO analyses (analysis_id, user_id, input_type, status, created_at, updated_at)
                VALUES (?, ?, ?, 'RECEIVED', now(), now())
                """)) {
            statement.setObject(1, id);
            statement.setLong(2, userId);
            statement.setString(3, type);
            statement.executeUpdate();
        }
        return id;
    }

    private static void insertInput(Connection connection, UUID id, String metadata, String text)
            throws SQLException {
        try (var statement = connection.prepareStatement("""
                INSERT INTO analysis_inputs
                    (analysis_id, original_text, processed_text, source_metadata, created_at, processed_at)
                VALUES (?, ?, ?, ?::jsonb, now(), now())
                """)) {
            statement.setObject(1, id);
            statement.setString(2, text);
            statement.setString(3, text);
            statement.setString(4, metadata);
            statement.executeUpdate();
        }
    }

    private static void insertPdf(Connection connection, UUID id, String hash) throws SQLException {
        try (var statement = connection.prepareStatement("""
                INSERT INTO analysis_pdf_documents
                    (analysis_id, content, media_type, size_bytes, sha256, created_at)
                VALUES (?, ?, 'application/pdf', ?, ?, now())
                """)) {
            statement.setObject(1, id);
            statement.setBytes(2, PDF);
            statement.setLong(3, PDF.length);
            statement.setString(4, hash);
            statement.executeUpdate();
        }
    }

    private static void insertAdmission(Connection connection, long userId, String type, UUID analysisId)
            throws SQLException {
        String state = analysisId == null ? "RESERVED" : "ACCEPTED";
        try (var statement = connection.prepareStatement("""
                INSERT INTO analysis_admissions
                    (admission_id, user_id, analysis_id, input_type, actor_mode, state,
                     reserved_at, expires_at, accepted_at)
                VALUES (?, ?, ?, ?, 'ADMIN_JWT', ?, now(), now() + interval '8 minutes',
                        CASE WHEN ? = 'ACCEPTED' THEN now() ELSE NULL END)
                """)) {
            statement.setObject(1, UUID.randomUUID());
            statement.setLong(2, userId);
            statement.setObject(3, analysisId);
            statement.setString(4, type);
            statement.setString(5, state);
            statement.setString(6, state);
            statement.executeUpdate();
        }
    }

    private static void insertIdempotency(Connection connection, long userId, String type,
            UUID analysisId) throws Exception {
        boolean accepted = analysisId != null;
        try (var statement = connection.prepareStatement("""
                INSERT INTO analysis_idempotency_keys
                    (idempotency_id, user_id, actor_mode, key_digest, payload_digest,
                     input_type, state, claim_token, analysis_id, created_at, updated_at,
                     claim_expires_at, accepted_at, expires_at)
                VALUES (?, ?, 'ADMIN_JWT', ?, ?, ?, ?, ?, ?, now(), now(),
                        CASE WHEN ? THEN NULL ELSE now() + interval '10 minutes' END,
                        CASE WHEN ? THEN now() ELSE NULL END, now() + interval '48 hours')
                """)) {
            statement.setObject(1, UUID.randomUUID());
            statement.setLong(2, userId);
            statement.setString(3, sha256(UUID.randomUUID().toString().getBytes(StandardCharsets.UTF_8)));
            statement.setString(4, sha256(type.getBytes(StandardCharsets.UTF_8)));
            statement.setString(5, type);
            statement.setString(6, accepted ? "ACCEPTED" : "IN_PROGRESS");
            statement.setObject(7, accepted ? null : UUID.randomUUID());
            statement.setObject(8, analysisId);
            statement.setBoolean(9, accepted);
            statement.setBoolean(10, accepted);
            statement.executeUpdate();
        }
    }

    private static void insertImage(Connection connection, UUID id, String mediaType, long size,
            String hash, int width, int height) throws SQLException {
        try (var statement = connection.prepareStatement("""
                INSERT INTO analysis_image_documents
                    (analysis_id, content, media_type, size_bytes, sha256, original_sha256,
                     original_size_bytes, width, height, normalization_version, created_at)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, 'fake-v1', now())
                """)) {
            statement.setObject(1, id);
            statement.setBytes(2, PNG);
            statement.setString(3, mediaType);
            statement.setLong(4, size);
            statement.setString(5, hash);
            statement.setString(6, hash);
            statement.setLong(7, PNG.length);
            statement.setInt(8, width);
            statement.setInt(9, height);
            statement.executeUpdate();
        }
    }

    private static void assertPdfPreserved(Connection connection, UUID id, String hash)
            throws SQLException {
        try (var statement = connection.prepareStatement("""
                SELECT document.content, document.media_type, document.size_bytes, document.sha256,
                       input.source_metadata ->> 'sha256' AS metadata_sha256,
                       (input.source_metadata ->> 'sizeBytes')::bigint AS metadata_size
                FROM analysis_pdf_documents document
                JOIN analysis_inputs input ON input.analysis_id = document.analysis_id
                WHERE document.analysis_id = ?
                """)) {
            statement.setObject(1, id);
            try (var rows = statement.executeQuery()) {
                assertThat(rows.next()).isTrue();
                assertThat(rows.getBytes("content")).isEqualTo(PDF);
                assertThat(rows.getString("media_type")).isEqualTo("application/pdf");
                assertThat(rows.getLong("size_bytes")).isEqualTo(PDF.length);
                assertThat(rows.getString("sha256")).isEqualTo(hash);
                assertThat(rows.getString("metadata_sha256")).isEqualTo(hash);
                assertThat(rows.getLong("metadata_size")).isEqualTo(PDF.length);
            }
        }
    }

    private static String constraint(Connection connection, String name) throws SQLException {
        try (var statement = connection.prepareStatement(
                "SELECT pg_get_constraintdef(oid) FROM pg_constraint WHERE conname = ?")) {
            statement.setString(1, name);
            try (var rows = statement.executeQuery()) {
                assertThat(rows.next()).isTrue();
                return rows.getString(1);
            }
        }
    }

    private static long singleLong(Connection connection, String sql) throws SQLException {
        try (var statement = connection.createStatement(); var rows = statement.executeQuery(sql)) {
            assertThat(rows.next()).isTrue();
            return rows.getLong(1);
        }
    }

    private static String singleString(Connection connection, String sql) throws SQLException {
        try (var statement = connection.createStatement(); var rows = statement.executeQuery(sql)) {
            assertThat(rows.next()).isTrue();
            return rows.getString(1);
        }
    }

    private static String sha256(byte[] bytes) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
        } catch (java.security.NoSuchAlgorithmException exception) {
            throw new IllegalStateException(exception);
        }
    }
}
