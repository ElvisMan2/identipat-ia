package com.mnk.identipatia.provisioning;

import org.flywaydb.core.api.MigrationInfo;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;

/** Approved LF-normalized Git blob SHA-256 values, independent of Flyway CRC checksums. */
public final class MigrationIntegrity {
    private static final String[] SCRIPTS = {
            "V1__baseline_schema.sql", "V2__standard_sessions_and_consent.sql",
            "V3__analysis_domain.sql", "V4__admin_analysis_access.sql",
            "V5__diagnostic_reporting.sql", "V6__protection_guidance_catalog.sql",
            "V7__seed_protection_guidance_catalog.sql", "V8__guidance_views.sql",
            "V9__persistent_user_consent.sql", "V10__analysis_admissions.sql",
            "V11__analysis_idempotency.sql", "V12__analysis_idempotency_claim_retention.sql",
            "V13__drop_users_phone.sql", "V14__allow_diagnostic_report_v1_1.sql",
            "V15__analysis_pdf_documents.sql", "V16__analysis_image_documents.sql",
            "V17__version_initial_report_content.sql", "V18__adapt_indecopi_physical_schema.sql"};
    private static final String[] SHA = {
            "249b8b915130b23c6d8206add257c55f08b70f373b1b9de9b87944d109cae50a",
            "7887f6d5cbbccffedb13d523d77338724155304944e27858f60e7ab09c74b8c2",
            "972413e216cbb7663a024c4617325d6fe2a5bbad761c13f5b6b84f6dc51b1656",
            "6172918d37c9cf4cbfa9b08dabdb10e886e45b62ac144d6c094f277a0d6c72f6",
            "4faf6a97b35ebd4f7593b3dc9931443101e46e19aa924f74920c9068dd1b69de",
            "982c87be4928cb9cb674afb829ef2a163e4a77a36acf7e11952df4261b047414",
            "ffa8c804e20331ac3192f642f9688cdcf66d35ba8d8fa7552fe245dff2c6ec48",
            "84165224ab8229768e01c43216866f997f18c8940ab500ebda80f571e7a26434",
            "9d9cfa5e478b49c207c1511685fa8aed2236db5a81eab3a410f90fe4018a70a3",
            "145d9d444d005d4a5f7a65f01c4bdcd8284b658976103623d88a92f99dafe0e6",
            "04138a1f454c7276d8f62f9e069bdc35727020e6e5fc105e5e4abb7600c4fab5",
            "0b62788d263756f7bca0538315500fdace0c6797b48d36b32580aee75b185c6f",
            "b81bcf16e5f56902b97c23a72805cfa36ff281d8b266e98310161ee150795ab2",
            "29d9932119f95107c98259838d33f2777f56df0539b1d58fc6ded990ab9ea5d1",
            "366e7e06fa4cf64a38a48494f34236376f2f5e9959e62e2bcd837762b9a4fab0",
            "10fe78ea06b29e05cedf10d420674e2acc62f6138fc77a0b42a471dae7f8e772",
            "24721867848051f98e4f5fe589962ad8e08e32dfde3397ec29f5a14e7b194a06",
            "200786eeb38e806512475eb9bbd20d04b1ab9ab1d40b8fda9886301587c3d565"};
    private MigrationIntegrity() {}

    public static void require(MigrationInfo[] infos) throws IOException {
        if (infos.length != SCRIPTS.length) throw new IOException("Migration inventory differs");
        for (int i = 0; i < SCRIPTS.length; i++) {
            if (!SCRIPTS[i].equals(infos[i].getScript())
                    || !Integer.toString(i + 1).equals(infos[i].getVersion().getVersion()))
                throw new IOException("Migration order or name differs");
            try (InputStream resource = MigrationIntegrity.class.getClassLoader()
                    .getResourceAsStream("db/migration/" + SCRIPTS[i])) {
                if (resource == null) throw new IOException("Migration resource missing");
                String normalized = new String(resource.readAllBytes(), StandardCharsets.UTF_8)
                        .replace("\r\n", "\n");
                byte[] digest = MessageDigest.getInstance("SHA-256")
                        .digest(normalized.getBytes(StandardCharsets.UTF_8));
                if (!SHA[i].equals(HexFormat.of().formatHex(digest)))
                    throw new IOException("Migration content differs");
            } catch (NoSuchAlgorithmException e) { throw new IllegalStateException(e); }
        }
    }
}
