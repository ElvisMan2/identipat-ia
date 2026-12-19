package com.mnk.identipatia.provisioning.e;

import com.mnk.identipatia.provisioning.DbIdentity;
import com.mnk.identipatia.provisioning.PrivilegePlan;
import com.mnk.identipatia.provisioning.RuntimeDatabaseChecks;
import com.mnk.identipatia.provisioning.RuntimeGate;
import com.mnk.identipatia.provisioning.SchemaContract;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** E01/E03/E04, executed only after external approvals; never selected by D.5. */
@org.junit.jupiter.api.parallel.ResourceLock("IDENTIPAT_E_PORT")
class EProvisioningContractIT {
    private static EIsolatedDatabase database;

    @BeforeAll static void provision() throws Exception {
        database = EIsolatedDatabase.openContract("provisioning_contract");
    }

    @AfterAll static void close() {
        if (database != null) database.close();
    }

    @Test void v18CatalogHistoryAndRuntimeIsolation() throws Exception {
        try (Connection c = database.runtimeConnection()) {
            DbIdentity.read(c).require(database.target(), database.runtimeUsername(), database.receipt().oid());
            SchemaContract.requireMigrated(c, false);
            assertThat(count(c, "SELECT count(*) FROM pg_attribute a JOIN pg_class t ON t.oid=a.attrelid "
                    + "JOIN pg_namespace n ON n.oid=t.relnamespace WHERE n.nspname='USR_IDENTIPAT_IA' "
                    + "AND t.relkind IN ('r','p') AND a.attnum>0 AND NOT a.attisdropped"))
                    .isEqualTo(290);
            assertThat(count(c, "SELECT count(*) FROM pg_constraint x JOIN pg_class t ON t.oid=x.conrelid "
                    + "JOIN pg_namespace n ON n.oid=t.relnamespace WHERE n.nspname='USR_IDENTIPAT_IA'"))
                    .isEqualTo(147);
            assertThat(count(c, "SELECT count(*) FROM pg_index x JOIN pg_class t ON t.oid=x.indrelid "
                    + "JOIN pg_class i ON i.oid=x.indexrelid JOIN pg_namespace n ON n.oid=t.relnamespace "
                    + "WHERE n.nspname='USR_IDENTIPAT_IA' AND NOT EXISTS "
                    + "(SELECT 1 FROM pg_constraint k WHERE k.conindid=i.oid)"))
                    .isEqualTo(22);
            assertThat(count(c, "SELECT count(*) FROM pg_class s JOIN pg_namespace n ON n.oid=s.relnamespace "
                    + "WHERE n.nspname='USR_IDENTIPAT_IA' AND s.relkind='S'"))
                    .isEqualTo(2);
            assertThat(count(c, "SELECT count(*) FROM public.flyway_schema_history "
                    + "WHERE success AND version ~ '^([1-9]|1[0-8])$'"))
                    .isEqualTo(18);
            assertThat(count(c, "SELECT count(*) FROM pg_class t JOIN pg_namespace n ON n.oid=t.relnamespace "
                    + "WHERE n.nspname='public' AND t.relkind IN ('r','p','S','v','m','f') "
                    + "AND t.relname<>'flyway_schema_history'"))
                    .isZero();
            for (String name : new String[]{"identipat.provisioning_mode", "identipat.provisioning_id",
                    "identipat.expected_database", "identipat.expected_server_addr",
                    "identipat.expected_server_port", "identipat.provisioning_started_at"}) {
                try (PreparedStatement p = c.prepareStatement("SELECT current_setting(?, true)")) {
                    p.setString(1, name);
                    try (ResultSet rows = p.executeQuery()) {
                        assertThat(rows.next()).isTrue();
                        assertThat(rows.getString(1)).isNull();
                    }
                }
            }
        }
    }

    @Test void approvedBootstrapHasOnlyInitialContent() throws Exception {
        try (Connection c = database.runtimeConnection()) {
            RuntimeDatabaseChecks.requireContent(c);
            assertThat(count(c, "SELECT count(*) FROM \"USR_IDENTIPAT_IA\".\"TG_CONTADOR_VERSION_GUIA\""))
                    .isEqualTo(7);
            assertThat(count(c, "SELECT count(*) FROM \"USR_IDENTIPAT_IA\".\"TC_GUIA_PROTECCION\" "
                    + "WHERE \"VC_ESTADO\"='ACTIVE'"))
                    .isEqualTo(7);
            assertThat(count(c, "SELECT count(*) FROM \"USR_IDENTIPAT_IA\".\"TG_AVISO_REPORTE\" "
                    + "WHERE \"VC_ESTADO\"='ACTIVE'"))
                    .isEqualTo(1);
            for (String table : new String[]{"TE_SESION_ESTANDAR", "TH_EVENTO_CONSENTIMIENTO",
                    "TH_ACEPTACION_TERMINOS", "TT_ANALISIS", "TT_ENTRADA_ANALISIS",
                    "TE_INVOCACION_IA", "TT_RESULTADO_ANALISIS", "TT_CONTEXTO_REPORTE",
                    "TT_ADMISION_ANALISIS", "TE_IDEMPOTENCIA_ANALISIS", "TT_DOCUMENTO_PDF_ANALISIS",
                    "TT_DOCUMENTO_IMAGEN_ANALISIS", "TE_VISUALIZACION_GUIA"}) {
                assertThat(count(c, "SELECT count(*) FROM \"USR_IDENTIPAT_IA\".\"" + table + "\""))
                        .as(table).isZero();
            }
        }
    }

    @Test void bootstrapAndOpeningNegativesRemainClosedUntilApproved() {
        assertThat(database.contractNegativesChecked()).isTrue();
    }

    @Test void runtimeHasOnlyApprovedAclAndCannotOwnOrAlter() throws Exception {
        try (Connection c = database.runtimeConnection()) {
            RuntimeDatabaseChecks.requireRuntimeRights(c, database.runtimeUsername());
            for (var entry : PrivilegePlan.TABLE_RIGHTS.entrySet()) {
                for (PrivilegePlan.Right right : PrivilegePlan.Right.values()) {
                    try (PreparedStatement p = c.prepareStatement("SELECT has_table_privilege(current_user, ?, ?)")) {
                        p.setString(1, "\"USR_IDENTIPAT_IA\".\"" + entry.getKey() + "\"");
                        p.setString(2, right.name());
                        try (ResultSet rows = p.executeQuery()) {
                            assertThat(rows.next()).isTrue();
                            assertThat(rows.getBoolean(1)).as(entry.getKey() + ":" + right)
                                    .isEqualTo(entry.getValue().contains(right));
                        }
                    }
                }
            }
            assertThatThrownBy(() -> {
                try (Statement statement = c.createStatement()) {
                    statement.execute("CREATE TABLE \"USR_IDENTIPAT_IA\".\"D5_FORBIDDEN\" (id int)");
                }
            }).isInstanceOf(SQLException.class);
        }
    }

    @Test void historyAndPhysicalForeignKeysMatchTheApprovedV18Contract() throws Exception {
        try (Connection c = database.migratorConnection()) {
            SchemaContract.requireMigrated(c, false);
            assertThat(count(c, "SELECT count(*) FROM public.flyway_schema_history "
                    + "WHERE success AND checksum IS NOT NULL")).isEqualTo(18);
            assertThat(count(c, "SELECT count(*) FROM public.flyway_schema_history "
                    + "WHERE NOT success OR version !~ '^([1-9]|1[0-8])$'"))
                    .isZero();
            assertThat(count(c, "SELECT count(DISTINCT version) FROM public.flyway_schema_history"))
                    .isEqualTo(18);
            assertThat(count(c, "SELECT count(*) FROM pg_constraint WHERE conname IN "
                    + "('FK_DOC_PDF_ANALISIS','FK_DOC_IMG_ANALISIS') AND confdeltype='c'"))
                    .isEqualTo(2);
            Flyway.configure().locations("classpath:db/migration")
                    .defaultSchema("public").schemas("public").table("flyway_schema_history")
                    .validateOnMigrate(true).baselineOnMigrate(false).cleanDisabled(true)
                    .outOfOrder(false).target("18").dataSource(database.migratorDataSource())
                    .load().validate();
        }
    }

    @Test void allNineteenTablesExposeCompleteAuditColumnsAndBootstrapActors() throws Exception {
        try (Connection c = database.runtimeConnection()) {
            assertThat(SchemaContract.TABLES).hasSize(19);
            for (String table : SchemaContract.TABLES) {
                try (PreparedStatement p = c.prepareStatement("""
                        SELECT a.attname, a.attnotnull, t.typname,
                               pg_get_expr(d.adbin, d.adrelid)
                        FROM pg_attribute a
                        JOIN pg_class x ON x.oid=a.attrelid
                        JOIN pg_namespace n ON n.oid=x.relnamespace
                        JOIN pg_type t ON t.oid=a.atttypid
                        LEFT JOIN pg_attrdef d ON d.adrelid=x.oid AND d.adnum=a.attnum
                        WHERE n.nspname='USR_IDENTIPAT_IA' AND x.relname=?
                          AND a.attname IN ('VC_USR_INS','DT_FECHA_INS','VC_HOST_INS',
                                            'VC_USR_UPD','DT_FECHA_UPD','VC_HOST_UPD')
                        """)) {
                    p.setString(1, table);
                    try (ResultSet rows = p.executeQuery()) {
                        int seen = 0;
                        while (rows.next()) {
                            String name = rows.getString(1);
                            boolean insert = name.endsWith("_INS");
                            assertThat(rows.getBoolean(2)).as(table + "." + name).isEqualTo(insert);
                            if ("DT_FECHA_INS".equals(name) || "DT_FECHA_UPD".equals(name))
                                assertThat(rows.getString(3)).isEqualTo("timestamptz");
                            assertThat(rows.getString(4)).as(table + "." + name + " default").isNull();
                            seen++;
                        }
                        assertThat(seen).as(table).isEqualTo(6);
                    }
                }
                assertThat(count(c, "SELECT count(*) FROM \"USR_IDENTIPAT_IA\".\"" + table
                        + "\" WHERE \"VC_USR_INS\" IS NULL OR \"DT_FECHA_INS\" IS NULL "
                        + "OR \"VC_HOST_INS\" IS NULL OR "
                        + "((\"VC_USR_UPD\" IS NULL)::int + "
                        + "(\"DT_FECHA_UPD\" IS NULL)::int + "
                        + "(\"VC_HOST_UPD\" IS NULL)::int) NOT IN (0,3)"))
                        .as(table + " audit rows").isZero();
            }
            for (String table : new String[]{"TM_USUARIO", "TG_DOCUMENTO_LEGAL",
                    "TH_DOCUMENTO_LEGAL", "TG_CONTADOR_VERSION_GUIA",
                    "TC_GUIA_PROTECCION", "TG_AVISO_REPORTE"}) {
                assertThat(count(c, "SELECT count(*) FROM \"USR_IDENTIPAT_IA\".\"" + table
                        + "\" WHERE \"VC_USR_INS\" NOT LIKE 'BST:%'"))
                        .as(table + " bootstrap actor").isZero();
            }
        }
    }

    @Test void auditWriterCategoriesMatchRuntimeDmlAndLegacyReadOnlyBehavior() throws Exception {
        try (Connection c = database.runtimeConnection()) {
            var tables = new java.util.HashSet<String>();
            for (String line : signatureLines("v18-audit-writers.tsv")) {
                String[] f = line.split("\\t", -1);
                assertThat(f).hasSize(6);
                assertThat(tables.add(f[0])).isTrue();
                for (char operation : new char[]{'I', 'U', 'D'}) {
                    if (f[2].indexOf(operation) < 0) continue;
                    String right = switch (operation) {
                        case 'I' -> "INSERT"; case 'U' -> "UPDATE"; default -> "DELETE";
                    };
                    try (PreparedStatement p = c.prepareStatement(
                            "SELECT has_table_privilege(current_user, ?, ?)")) {
                        p.setString(1, "\"USR_IDENTIPAT_IA\".\"" + f[0] + "\"");
                        p.setString(2, right);
                        try (ResultSet rows = p.executeQuery()) {
                            assertThat(rows.next()).isTrue();
                            assertThat(rows.getBoolean(1)).as(f[0] + " " + right).isTrue();
                        }
                    }
                }
                if (f[1].equals("APPEND_ONLY")) {
                    try (PreparedStatement p = c.prepareStatement(
                            "SELECT has_table_privilege(current_user, ?, 'UPDATE')")) {
                        p.setString(1, "\"USR_IDENTIPAT_IA\".\"" + f[0] + "\"");
                        try (ResultSet rows = p.executeQuery()) {
                            assertThat(rows.next()).isTrue();
                            assertThat(rows.getBoolean(1)).as(f[0] + " no UPDATE writer").isFalse();
                        }
                    }
                }
                if (f[1].equals("HISTORICAL_NO_WRITER")) {
                    assertThat(count(c, "SELECT count(*) FROM \"USR_IDENTIPAT_IA\".\"" + f[0] + "\""))
                            .as(f[0] + " no new bootstrap event").isZero();
                }
            }
            assertThat(tables).containsExactlyInAnyOrderElementsOf(SchemaContract.TABLES);
        }
    }

    @Test void runtimeCannotWriteInstitutionalRowsOrHistoryOrAcquireMigratorRole() throws Exception {
        for (String sql : new String[]{
                "UPDATE \"USR_IDENTIPAT_IA\".\"TT_RESULTADO_ANALISIS\" "
                        + "SET \"JS_RESULTADO\"=\"JS_RESULTADO\" WHERE false",
                "DELETE FROM \"USR_IDENTIPAT_IA\".\"TH_DOCUMENTO_LEGAL\" WHERE false",
                "UPDATE public.flyway_schema_history SET checksum=checksum WHERE false",
                "SET ROLE d5_migrator",
                "GRANT SELECT ON \"USR_IDENTIPAT_IA\".\"TM_USUARIO\" TO PUBLIC"}) {
            assertThatThrownBy(() -> {
                try (Connection c = database.runtimeConnection(); Statement s = c.createStatement()) {
                    s.execute(sql);
                }
            }).as(sql).isInstanceOf(SQLException.class);
        }
        try (Connection c = database.runtimeConnection()) {
            for (String sequence : SchemaContract.SEQUENCES) {
                try (PreparedStatement p = c.prepareStatement(
                        "SELECT has_sequence_privilege(current_user, ?, 'USAGE'), "
                                + "has_sequence_privilege(current_user, ?, 'UPDATE')")) {
                    String name = "\"USR_IDENTIPAT_IA\".\"" + sequence + "\"";
                    p.setString(1, name); p.setString(2, name);
                    try (ResultSet rows = p.executeQuery()) {
                        assertThat(rows.next()).isTrue();
                        assertThat(rows.getBoolean(1)).isTrue();
                        assertThat(rows.getBoolean(2)).isFalse();
                    }
                }
            }
        }
    }

    @Test void gateRejectsWrongAuthorizationDestinationRoleAndHikariOverrides() {
        RuntimeGate.requireReady(database.approvedGateEnvironment());
        assertThatThrownBy(() -> RuntimeGate.requireReady(database.approvedGateEnvironment()
                .withProperty("IDENTIPAT_OPEN_AUTH_SHA256", "0".repeat(64))))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("startup denied");
        assertThatThrownBy(() -> RuntimeGate.requireReady(database.approvedGateEnvironment()
                .withProperty("spring.datasource.username", "d5_migrator")))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("startup denied");
        assertThatThrownBy(() -> RuntimeGate.requireReady(database.approvedGateEnvironment()
                .withProperty("spring.datasource.url", database.runtimeUrl().replace(
                        "/" + database.target().database() + "?", "/postgres?"))))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("startup denied");
        assertThatThrownBy(() -> RuntimeGate.requireReady(database.approvedGateEnvironment()
                .withProperty("spring.datasource.hikari.jdbc-url", database.runtimeUrl())))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("startup denied");
    }

    @Test void databaseRejectsMissingInsertAuditAndPartialUpdateAudit() throws Exception {
        try (Connection c = database.runtimeConnection()) {
            c.setAutoCommit(false);
            try {
                assertThatThrownBy(() -> {
                    try (Statement s = c.createStatement()) {
                        s.execute("""
                                INSERT INTO "USR_IDENTIPAT_IA"."TM_USUARIO"
                                ("VC_DOCUMENTO_IDENTIDAD","VC_ESTADO","DT_FECHA_INS","VC_HOST_INS")
                                VALUES ('E06-MISSING-ACTOR','A',clock_timestamp(),'127.0.0.1')
                                """);
                    }
                }).isInstanceOf(SQLException.class);
            } finally { c.rollback(); }
            try {
                assertThatThrownBy(() -> {
                    try (Statement s = c.createStatement()) {
                        s.execute("""
                                UPDATE "USR_IDENTIPAT_IA"."TM_USUARIO"
                                SET "VC_USR_UPD"='ADM:1', "DT_FECHA_UPD"=NULL,
                                    "VC_HOST_UPD"=NULL
                                WHERE "VC_USR_INS"='BST:ADMIN_PROVISIONING'
                                """);
                    }
                }).isInstanceOf(SQLException.class);
            } finally { c.rollback(); }
        }
    }

    @Test void jdbcTablesPartialIndexesAndSequenceOwnershipMatchApprovedDefinitions() throws Exception {
        try (Connection c = database.runtimeConnection()) {
            for (String[] signature : new String[][]{
                    {"TT_ADMISION_ANALISIS", "UU_ID_ADMISION", "uuid"},
                    {"TT_ADMISION_ANALISIS", "DT_FECHA_ADMISION", "timestamptz"},
                    {"TE_IDEMPOTENCIA_ANALISIS", "UU_ID_IDEMPOTENCIA", "uuid"},
                    {"TE_IDEMPOTENCIA_ANALISIS", "DT_EXPIRACION_CLAIM", "timestamptz"},
                    {"TT_ENTRADA_ANALISIS", "JS_METADATA_ORIGEN", "jsonb"},
                    {"TT_DOCUMENTO_PDF_ANALISIS", "BY_CONTENIDO", "bytea"},
                    {"TT_DOCUMENTO_IMAGEN_ANALISIS", "BY_CONTENIDO", "bytea"}}) {
                try (PreparedStatement p = c.prepareStatement("""
                        SELECT t.typname FROM pg_attribute a
                        JOIN pg_class x ON x.oid=a.attrelid
                        JOIN pg_namespace n ON n.oid=x.relnamespace
                        JOIN pg_type t ON t.oid=a.atttypid
                        WHERE n.nspname='USR_IDENTIPAT_IA' AND x.relname=? AND a.attname=?
                          AND a.attnum>0 AND NOT a.attisdropped
                        """)) {
                    p.setString(1, signature[0]); p.setString(2, signature[1]);
                    try (ResultSet rows = p.executeQuery()) {
                        assertThat(rows.next()).as(signature[0] + "." + signature[1]).isTrue();
                        assertThat(rows.getString(1)).isEqualTo(signature[2]);
                        assertThat(rows.next()).isFalse();
                    }
                }
            }
            assertThat(count(c, "SELECT count(*) FROM pg_index x "
                    + "JOIN pg_class i ON i.oid=x.indexrelid "
                    + "JOIN pg_namespace n ON n.oid=i.relnamespace "
                    + "WHERE n.nspname='USR_IDENTIPAT_IA' AND x.indpred IS NOT NULL "
                    + "AND i.relname IN ('IDX_ADMISION_ANALISIS_03',"
                    + "'UK_IDEMPOTENCIA_ANALISIS_02','UK_IDEMPOTENCIA_ANALISIS_03')"))
                    .isEqualTo(3);
            assertThat(count(c, "SELECT count(*) FROM pg_class s "
                    + "JOIN pg_namespace n ON n.oid=s.relnamespace "
                    + "JOIN pg_roles r ON r.oid=s.relowner "
                    + "JOIN pg_sequence q ON q.seqrelid=s.oid "
                    + "WHERE n.nspname='USR_IDENTIPAT_IA' AND s.relkind='S' "
                    + "AND r.rolname='d5_migrator' AND q.seqincrement=1 "
                    + "AND s.relname IN ('SEQ_TM_USUARIO_NU_ID_USUARIO',"
                    + "'SEQ_TG_AVISO_REP_NU_VERSION')"))
                    .isEqualTo(2);
            assertThat(count(c, "SELECT count(*) FROM pg_depend d "
                    + "JOIN pg_class s ON s.oid=d.objid "
                    + "WHERE s.oid='\"USR_IDENTIPAT_IA\".\"SEQ_TM_USUARIO_NU_ID_USUARIO\"'::regclass "
                    + "AND d.deptype='i'"))
                    .isPositive();
            assertThat(count(c, "SELECT count(*) FROM pg_depend d "
                    + "JOIN pg_class s ON s.oid=d.objid "
                    + "WHERE s.oid='\"USR_IDENTIPAT_IA\".\"SEQ_TG_AVISO_REP_NU_VERSION\"'::regclass "
                    + "AND d.deptype IN ('a','i')"))
                    .isZero();
        }
    }

    @Test void allTwoHundredNinetyColumnsMatchTheReviewedIndependentSignature() throws Exception {
        List<String> expected;
        try (var resource = EProvisioningContractIT.class.getClassLoader()
                .getResourceAsStream("provisioning/e/v18-columns.tsv")) {
            assertThat(resource).isNotNull();
            expected = Arrays.stream(new String(resource.readAllBytes(), StandardCharsets.UTF_8)
                    .split("\\R")).filter(line -> !line.isBlank()).sorted().toList();
        }
        assertThat(expected).hasSize(290);
        try (Connection c = database.runtimeConnection(); Statement s = c.createStatement();
             ResultSet rows = s.executeQuery("""
                     SELECT t.relname, a.attname, format_type(a.atttypid, NULL),
                            a.atttypmod, a.attnotnull
                     FROM pg_attribute a
                     JOIN pg_class t ON t.oid=a.attrelid
                     JOIN pg_namespace n ON n.oid=t.relnamespace
                     WHERE n.nspname='USR_IDENTIPAT_IA' AND t.relkind IN ('r','p')
                       AND a.attnum>0 AND NOT a.attisdropped
                     """)) {
            var actual = new java.util.ArrayList<String>();
            while (rows.next()) {
                actual.add(String.join("\t", rows.getString(1), rows.getString(2),
                        rows.getString(3), Integer.toString(rows.getInt(4)),
                        rows.getBoolean(5) ? "TRUE" : "FALSE"));
            }
            assertThat(actual).hasSize(290);
            assertThat(actual.stream().sorted().toList()).containsExactlyElementsOf(expected);
        }
    }

    @Test void allConstraintsAndExplicitIndexesMatchReviewedNameInventories() throws Exception {
        try (Connection c = database.runtimeConnection()) {
            assertNames(c, """
                    SELECT x.conname FROM pg_constraint x
                    JOIN pg_class t ON t.oid=x.conrelid
                    JOIN pg_namespace n ON n.oid=t.relnamespace
                    WHERE n.nspname='USR_IDENTIPAT_IA'
                    """, "v18-constraints.txt", 147);
            assertNames(c, """
                    SELECT i.relname FROM pg_index x
                    JOIN pg_class t ON t.oid=x.indrelid
                    JOIN pg_class i ON i.oid=x.indexrelid
                    JOIN pg_namespace n ON n.oid=t.relnamespace
                    WHERE n.nspname='USR_IDENTIPAT_IA' AND NOT EXISTS
                      (SELECT 1 FROM pg_constraint k WHERE k.conindid=i.oid)
                    """, "v18-indexes.txt", 22);
        }
    }

    @Test void approvedConstraintKeysActionsAndIndexOrderMatchPhysicalCatalog() throws Exception {
        try (Connection c = database.runtimeConnection()) {
            for (String line : signatureLines("v18-constraint-definitions.tsv")) {
                String[] expected = line.split("\\t", -1);
                try (PreparedStatement p = c.prepareStatement("""
                        SELECT x.contype::text,
                               coalesce((SELECT string_agg(a.attname, ',' ORDER BY k.ordinality)
                                 FROM unnest(x.conkey) WITH ORDINALITY k(attnum, ordinality)
                                 JOIN pg_attribute a ON a.attrelid=x.conrelid AND a.attnum=k.attnum), ''),
                               coalesce(r.relname, ''),
                               coalesce((SELECT string_agg(a.attname, ',' ORDER BY k.ordinality)
                                 FROM unnest(x.confkey) WITH ORDINALITY k(attnum, ordinality)
                                 JOIN pg_attribute a ON a.attrelid=x.confrelid AND a.attnum=k.attnum), ''),
                               x.confupdtype::text, x.confdeltype::text, x.confmatchtype::text,
                               x.condeferrable, x.condeferred, x.convalidated,
                               pg_get_constraintdef(x.oid, true)
                        FROM pg_constraint x
                        JOIN pg_class t ON t.oid=x.conrelid
                        JOIN pg_namespace n ON n.oid=t.relnamespace
                        LEFT JOIN pg_class r ON r.oid=x.confrelid
                        WHERE n.nspname='USR_IDENTIPAT_IA' AND t.relname=? AND x.conname=?
                        """)) {
                    p.setString(1, expected[0]); p.setString(2, expected[1]);
                    try (ResultSet rows = p.executeQuery()) {
                        assertThat(rows.next()).as(expected[1]).isTrue();
                        assertThat(rows.getString(1)).as(expected[1] + " type").isEqualTo(expected[2]);
                        assertThat(rows.getString(2)).as(expected[1] + " local key").isEqualTo(expected[3]);
                        assertThat(rows.getString(3)).as(expected[1] + " target table").isEqualTo(expected[4]);
                        assertThat(rows.getString(4)).as(expected[1] + " target key").isEqualTo(expected[5]);
                        assertThat(rows.getBoolean(8)).as(expected[1] + " deferrable").isFalse();
                        assertThat(rows.getBoolean(9)).as(expected[1] + " deferred").isFalse();
                        assertThat(rows.getBoolean(10)).as(expected[1] + " validated").isTrue();
                        if ("f".equals(expected[2])) {
                            assertThat(action(rows.getString(5))).isEqualTo(expected[6]);
                            assertThat(action(rows.getString(6))).isEqualTo(expected[7]);
                            assertThat(matchType(rows.getString(7))).isEqualTo(expected[8]);
                        } else if ("c".equals(expected[2])) {
                            assertExpressionWitnesses(expected[9], rows.getString(11), expected[1]);
                        }
                        assertThat(rows.next()).as(expected[1] + " unique row").isFalse();
                    }
                }
            }
            for (String line : signatureLines("v18-index-definitions.tsv")) {
                String[] expected = line.split("\\t", -1);
                try (PreparedStatement p = c.prepareStatement("""
                        SELECT t.relname, i.indisunique, i.indnkeyatts, i.indnatts,
                               i.indisvalid, i.indisready, am.amname,
                               pg_get_expr(i.indpred, i.indrelid), i.indexrelid
                        FROM pg_index i
                        JOIN pg_class t ON t.oid=i.indrelid
                        JOIN pg_class ix ON ix.oid=i.indexrelid
                        JOIN pg_namespace n ON n.oid=ix.relnamespace
                        JOIN pg_am am ON am.oid=ix.relam
                        WHERE n.nspname='USR_IDENTIPAT_IA' AND ix.relname=?
                        """)) {
                    p.setString(1, expected[1]);
                    try (ResultSet rows = p.executeQuery()) {
                        assertThat(rows.next()).as(expected[1]).isTrue();
                        assertThat(rows.getString(1)).isEqualTo(expected[0]);
                        assertThat(rows.getBoolean(2)).isEqualTo(Boolean.parseBoolean(expected[2]));
                        String[] keys = expected[3].split(",");
                        assertThat(rows.getInt(3)).isEqualTo(keys.length);
                        assertThat(rows.getInt(4)).isEqualTo(keys.length);
                        assertThat(rows.getBoolean(5)).isTrue();
                        assertThat(rows.getBoolean(6)).isTrue();
                        assertThat(rows.getString(7)).isEqualTo("btree");
                        if (expected[4].isEmpty()) assertThat(rows.getString(8)).isNull();
                        else assertExpressionWitnesses(expected[4], rows.getString(8), expected[1]);
                        long oid = rows.getLong(9);
                        for (int position = 1; position <= keys.length; position++) {
                            try (PreparedStatement key = c.prepareStatement(
                                    "SELECT pg_get_indexdef(?::oid, ?, true)")) {
                                key.setLong(1, oid); key.setInt(2, position);
                                try (ResultSet definition = key.executeQuery()) {
                                    assertThat(definition.next()).isTrue();
                                    assertThat(normalizedKey(definition.getString(1)))
                                            .as(expected[1] + " key " + position)
                                            .isEqualTo(normalizedKey(keys[position - 1]));
                                }
                            }
                        }
                        assertThat(rows.next()).isFalse();
                    }
                }
            }
        }
    }

    @Test void approvedCheckExpressionsAndIndexDefinitionsCanonicalizeExactly() throws Exception {
        try (Connection c = database.migratorConnection(); Statement s = c.createStatement()) {
            var byTable = new java.util.LinkedHashMap<String, java.util.List<String>>();
            for (String line : signatureLines("v18-columns.tsv")) {
                String[] f = line.split("\\t", -1);
                byTable.computeIfAbsent(f[0], ignored -> new java.util.ArrayList<>())
                        .add(quoted(f[1]) + " " + columnType(f[2], Integer.parseInt(f[3])));
            }
            assertThat(byTable).hasSize(19);
            for (var entry : byTable.entrySet())
                s.execute("CREATE TEMP TABLE " + tempTable(entry.getKey()) + " ("
                        + String.join(",", entry.getValue()) + ")");

            for (String line : signatureLines("v18-constraint-definitions.tsv")) {
                String[] f = line.split("\\t", -1);
                if (!"c".equals(f[2])) continue;
                s.execute("ALTER TABLE pg_temp." + tempTable(f[0]) + " ADD CONSTRAINT "
                        + quoted(f[1]) + " CHECK (" + f[9] + ")");
                String actual = constraintDefinition(c, "USR_IDENTIPAT_IA", f[0], f[1]);
                String expected = constraintDefinition(c, tempSchema(c),
                        "D5_EXPECTED_" + f[0], f[1]);
                assertThat(actual).as(f[1] + " canonical CHECK").isEqualTo(expected);
            }

            for (String line : signatureLines("v18-index-definitions.tsv")) {
                String[] f = line.split("\\t", -1);
                String temporaryName = "D5_EXPECTED_" + f[1];
                s.execute("CREATE " + (Boolean.parseBoolean(f[2]) ? "UNIQUE " : "")
                        + "INDEX " + quoted(temporaryName) + " ON pg_temp."
                        + tempTable(f[0]) + " (" + f[3] + ")"
                        + (f[4].isEmpty() ? "" : " WHERE " + f[4]));
                var actual = indexDefinition(c, "USR_IDENTIPAT_IA", f[1]);
                var expected = indexDefinition(c, tempSchema(c), temporaryName);
                assertThat(actual).as(f[1] + " canonical ordered keys/predicate/options")
                        .isEqualTo(expected);
            }
        }
    }

    private static String columnType(String type, int typmod) {
        if (type.equals("character varying") || type.equals("character"))
            return type + "(" + (typmod - 4) + ")";
        assertThat(typmod).isEqualTo(-1);
        return type;
    }

    private static String quoted(String name) {
        assertThat(name).matches("[A-Z][A-Z0-9_]*");
        return "\"" + name + "\"";
    }

    private static String tempTable(String physicalTable) {
        return quoted("D5_EXPECTED_" + physicalTable);
    }

    private static String tempSchema(Connection c) throws SQLException {
        try (Statement s = c.createStatement();
             ResultSet rows = s.executeQuery("SELECT pg_my_temp_schema()::regnamespace::text")) {
            assertThat(rows.next()).isTrue();
            return rows.getString(1);
        }
    }

    private static String constraintDefinition(Connection c, String schema, String table,
            String name) throws SQLException {
        try (PreparedStatement p = c.prepareStatement("""
                SELECT pg_get_constraintdef(x.oid, true)
                FROM pg_constraint x
                JOIN pg_class t ON t.oid=x.conrelid
                JOIN pg_namespace n ON n.oid=t.relnamespace
                WHERE n.nspname=? AND t.relname=? AND x.conname=?
                """)) {
            p.setString(1, schema); p.setString(2, table); p.setString(3, name);
            try (ResultSet rows = p.executeQuery()) {
                assertThat(rows.next()).as(name).isTrue();
                String result = rows.getString(1);
                assertThat(rows.next()).isFalse();
                return result;
            }
        }
    }

    private static java.util.List<String> indexDefinition(Connection c, String schema,
            String name) throws SQLException {
        try (PreparedStatement p = c.prepareStatement("""
                SELECT i.indexrelid, i.indnkeyatts, i.indnatts, i.indisunique,
                       i.indoption::text, i.indclass::text, i.indcollation::text,
                       pg_get_expr(i.indpred, i.indrelid)
                FROM pg_index i
                JOIN pg_class x ON x.oid=i.indexrelid
                JOIN pg_namespace n ON n.oid=x.relnamespace
                WHERE n.nspname=? AND x.relname=?
                """)) {
            p.setString(1, schema); p.setString(2, name);
            try (ResultSet rows = p.executeQuery()) {
                assertThat(rows.next()).as(name).isTrue();
                long oid = rows.getLong(1);
                int keys = rows.getInt(2);
                var result = new java.util.ArrayList<String>();
                result.add(Integer.toString(keys));
                result.add(Integer.toString(rows.getInt(3)));
                result.add(Boolean.toString(rows.getBoolean(4)));
                result.add(rows.getString(5));
                result.add(rows.getString(6));
                result.add(rows.getString(7));
                result.add(rows.getString(8));
                assertThat(rows.next()).isFalse();
                for (int position = 1; position <= keys; position++) {
                    try (PreparedStatement key = c.prepareStatement(
                            "SELECT pg_get_indexdef(?::oid, ?, true)")) {
                        key.setLong(1, oid); key.setInt(2, position);
                        try (ResultSet definition = key.executeQuery()) {
                            assertThat(definition.next()).isTrue();
                            result.add(definition.getString(1));
                        }
                    }
                }
                return result;
            }
        }
    }

    private static String action(String code) {
        return switch (code) {
            case "a" -> "NO ACTION"; case "r" -> "RESTRICT"; case "c" -> "CASCADE";
            case "n" -> "SET NULL"; case "d" -> "SET DEFAULT";
            default -> throw new IllegalArgumentException("Unknown FK action " + code);
        };
    }

    private static String matchType(String code) {
        return switch (code) {
            case "s" -> "SIMPLE"; case "f" -> "FULL"; case "p" -> "PARTIAL";
            default -> throw new IllegalArgumentException("Unknown FK match " + code);
        };
    }

    private static String normalizedKey(String text) {
        return text.replace("\"", "").replace("(", "").replace(")", "")
                .replaceAll("\\s+", "").toUpperCase(java.util.Locale.ROOT);
    }

    private static void assertExpressionWitnesses(String expected, String actual, String name) {
        assertThat(actual).as(name + " expression").isNotBlank();
        for (var pattern : new String[]{"\\\"([A-Z0-9_]+)\\\"", "'((?:''|[^'])*)'"}) {
            var source = java.util.regex.Pattern.compile(pattern).matcher(expected);
            var observed = java.util.regex.Pattern.compile(pattern).matcher(actual);
            var required = new java.util.ArrayList<String>();
            var found = new java.util.ArrayList<String>();
            while (source.find()) required.add(source.group(1));
            while (observed.find()) found.add(observed.group(1));
            int at = 0;
            for (String token : found) if (at < required.size() && token.equals(required.get(at))) at++;
            assertThat(at).as(name + " expression tokens " + required).isEqualTo(required.size());
        }
        if (expected.contains(" ~ ")) assertThat(actual).as(name + " regex").contains("~");
        if (expected.contains(" IS NULL")) assertThat(actual).as(name + " null check").contains("IS NULL");
        if (expected.contains(" IS NOT NULL")) assertThat(actual).as(name + " nonnull check").contains("IS NOT NULL");
    }

    private static List<String> signatureLines(String name) throws Exception {
        try (var resource = EProvisioningContractIT.class.getClassLoader()
                .getResourceAsStream("provisioning/e/" + name)) {
            assertThat(resource).isNotNull();
            return Arrays.stream(new String(resource.readAllBytes(), StandardCharsets.UTF_8)
                    .split("\\R")).filter(line -> !line.isBlank()).toList();
        }
    }

    private static void assertNames(Connection c, String sql, String resourceName, int count)
            throws Exception {
        List<String> expected;
        try (var resource = EProvisioningContractIT.class.getClassLoader()
                .getResourceAsStream("provisioning/e/" + resourceName)) {
            assertThat(resource).isNotNull();
            expected = Arrays.stream(new String(resource.readAllBytes(), StandardCharsets.UTF_8)
                    .split("\\R")).filter(line -> !line.isBlank()).sorted().toList();
        }
        assertThat(expected).hasSize(count);
        try (Statement s = c.createStatement(); ResultSet rows = s.executeQuery(sql)) {
            var actual = new java.util.ArrayList<String>();
            while (rows.next()) actual.add(rows.getString(1));
            assertThat(actual).hasSize(count);
            assertThat(actual.stream().sorted().toList()).containsExactlyElementsOf(expected);
        }
    }

    private static long count(Connection c, String sql) throws SQLException {
        try (Statement s = c.createStatement(); ResultSet rows = s.executeQuery(sql)) {
            assertThat(rows.next()).isTrue();
            return rows.getLong(1);
        }
    }
}
