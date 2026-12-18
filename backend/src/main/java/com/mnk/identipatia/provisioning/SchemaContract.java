package com.mnk.identipatia.provisioning;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Catalog checks are repeated after migration; V18 itself contains the full column signature. */
public final class SchemaContract {
    public static final String SCHEMA = "USR_IDENTIPAT_IA";
    public static final Set<String> TABLES = Set.of("TC_GUIA_PROTECCION", "TE_IDEMPOTENCIA_ANALISIS",
            "TE_INVOCACION_IA", "TE_SESION_ESTANDAR", "TE_VISUALIZACION_GUIA", "TG_AVISO_REPORTE",
            "TG_CONTADOR_VERSION_GUIA", "TG_DOCUMENTO_LEGAL", "TH_ACEPTACION_TERMINOS",
            "TH_DOCUMENTO_LEGAL", "TH_EVENTO_CONSENTIMIENTO", "TM_USUARIO", "TT_ADMISION_ANALISIS",
            "TT_ANALISIS", "TT_CONTEXTO_REPORTE", "TT_DOCUMENTO_IMAGEN_ANALISIS",
            "TT_DOCUMENTO_PDF_ANALISIS", "TT_ENTRADA_ANALISIS", "TT_RESULTADO_ANALISIS");
    public static final Set<String> SEQUENCES = Set.of("SEQ_TM_USUARIO_NU_ID_USUARIO",
            "SEQ_TG_AVISO_REP_NU_VERSION");
    private SchemaContract() {}

    public static void requireFresh(Connection c) throws SQLException {
        try (Statement s = c.createStatement(); ResultSet rs = s.executeQuery(
                "SELECT count(*) FROM pg_class c JOIN pg_namespace n ON n.oid=c.relnamespace "
                + "WHERE n.nspname NOT LIKE 'pg_%' AND n.nspname<>'information_schema' "
                + "AND c.relkind IN ('r','p','S','v','m','f')")) {
            rs.next(); if (rs.getLong(1) != 0) throw new SQLException("New database contains objects or Flyway history");
        }
        try (Statement s = c.createStatement(); ResultSet rs = s.executeQuery(
                "SELECT count(*) FROM pg_namespace WHERE nspname='USR_IDENTIPAT_IA'")) {
            rs.next(); if (rs.getLong(1) != 0) throw new SQLException("Application schema already exists");
        }
    }

    public static void requireMigrated(Connection c, boolean requireEmpty) throws SQLException {
        if (!names(c, "SELECT c.relname FROM pg_class c JOIN pg_namespace n ON n.oid=c.relnamespace "
                + "WHERE n.nspname='USR_IDENTIPAT_IA' AND c.relkind IN ('r','p')").equals(TABLES))
            throw new SQLException("Table inventory mismatch");
        if (!names(c, "SELECT c.relname FROM pg_class c JOIN pg_namespace n ON n.oid=c.relnamespace "
                + "WHERE n.nspname='USR_IDENTIPAT_IA' AND c.relkind='S'").equals(SEQUENCES))
            throw new SQLException("Sequence inventory mismatch");
        requireCount(c, "SELECT count(*) FROM pg_attribute a JOIN pg_class c ON c.oid=a.attrelid "
                + "JOIN pg_namespace n ON n.oid=c.relnamespace WHERE n.nspname='USR_IDENTIPAT_IA' "
                + "AND c.relkind IN ('r','p') AND a.attnum>0 AND NOT a.attisdropped", 290);
        requireCount(c, "SELECT count(*) FROM pg_constraint x JOIN pg_class c ON c.oid=x.conrelid "
                + "JOIN pg_namespace n ON n.oid=c.relnamespace WHERE n.nspname='USR_IDENTIPAT_IA'", 147);
        if (!names(c, "SELECT x.conname FROM pg_constraint x JOIN pg_class c ON c.oid=x.conrelid "
                + "JOIN pg_namespace n ON n.oid=c.relnamespace WHERE n.nspname='USR_IDENTIPAT_IA'")
                .equals(approvedInventory("v_expected_constraints")))
            throw new SQLException("Constraint inventory mismatch");
        if (!names(c, "SELECT i.relname FROM pg_index x JOIN pg_class t ON t.oid=x.indrelid "
                + "JOIN pg_class i ON i.oid=x.indexrelid JOIN pg_namespace n ON n.oid=t.relnamespace "
                + "WHERE n.nspname='USR_IDENTIPAT_IA' AND NOT EXISTS "
                + "(SELECT 1 FROM pg_constraint k WHERE k.conindid=i.oid)")
                .equals(approvedInventory("v_expected_indexes")))
            throw new SQLException("Index inventory mismatch");
        requireCount(c, "SELECT count(*) FROM pg_class c JOIN pg_namespace n ON n.oid=c.relnamespace "
                + "WHERE n.nspname='public' AND c.relkind IN ('r','p','S','v','m','f') "
                + "AND c.relname<>'flyway_schema_history'", 0);
        requireHistory(c);
        for (String table : TABLES) requireAuditColumns(c, table);
        if (requireEmpty) for (String table : TABLES) requireCount(c,
                "SELECT count(*) FROM \"USR_IDENTIPAT_IA\".\"" + table + "\"", 0);
    }

    public static void requireMigratorOwnership(Connection c, String migrator) throws SQLException {
        try (PreparedStatement p = c.prepareStatement("SELECT count(*) FROM pg_class x JOIN pg_namespace n "
                + "ON n.oid=x.relnamespace JOIN pg_roles r ON r.oid=x.relowner "
                + "WHERE n.nspname='USR_IDENTIPAT_IA' AND x.relkind IN ('r','p','S') AND r.rolname<>?")) {
            p.setString(1, migrator);
            try (ResultSet rs = p.executeQuery()) {
                rs.next(); if (rs.getLong(1) != 0) throw new SQLException("Migrator ownership mismatch");
            }
        }
        try (PreparedStatement p = c.prepareStatement("SELECT count(*) FROM pg_namespace n "
                + "JOIN pg_roles r ON r.oid=n.nspowner WHERE n.nspname='USR_IDENTIPAT_IA' "
                + "AND r.rolname=?")) {
            p.setString(1, migrator);
            try (ResultSet rs = p.executeQuery()) {
                rs.next(); if (rs.getLong(1) != 1) throw new SQLException("Application schema owner differs");
            }
        }
        try (PreparedStatement p = c.prepareStatement("SELECT count(*) FROM pg_class x "
                + "JOIN pg_roles r ON r.oid=x.relowner WHERE x.oid='public.flyway_schema_history'::regclass "
                + "AND r.rolname=?")) {
            p.setString(1, migrator);
            try (ResultSet rs = p.executeQuery()) {
                rs.next(); if (rs.getLong(1) != 1) throw new SQLException("Flyway history owner differs");
            }
        }
    }

    private static void requireAuditColumns(Connection c, String table) throws SQLException {
        try (PreparedStatement p = c.prepareStatement("SELECT count(*) FROM pg_attribute a JOIN pg_class t "
                + "ON t.oid=a.attrelid JOIN pg_namespace n ON n.oid=t.relnamespace "
                + "WHERE n.nspname='USR_IDENTIPAT_IA' AND t.relname=? AND "
                + "((a.attname IN ('VC_USR_INS','VC_HOST_INS') AND a.attnotnull) "
                + "OR (a.attname='DT_FECHA_INS' AND a.attnotnull AND a.atttypid='timestamptz'::regtype) "
                + "OR (a.attname IN ('VC_USR_UPD','DT_FECHA_UPD','VC_HOST_UPD') AND NOT a.attnotnull))")) {
            p.setString(1, table);
            try (ResultSet rs = p.executeQuery()) {
                rs.next(); if (rs.getLong(1) != 6) throw new SQLException("Audit column mismatch");
            }
        }
    }

    private static Set<String> approvedInventory(String variable) throws SQLException {
        try (InputStream resource = SchemaContract.class.getClassLoader()
                .getResourceAsStream("db/migration/V18__adapt_indecopi_physical_schema.sql")) {
            if (resource == null) throw new SQLException("Approved V18 resource missing");
            String sql = new String(resource.readAllBytes(), StandardCharsets.UTF_8);
            Matcher array = Pattern.compile(Pattern.quote(variable) + " text\\[\\] := ARRAY\\[(.*?)\\];",
                    Pattern.DOTALL).matcher(sql);
            if (!array.find()) throw new SQLException("Approved V18 inventory missing");
            Matcher name = Pattern.compile("'([A-Z][A-Z0-9_]*)'").matcher(array.group(1));
            Set<String> values = new TreeSet<>();
            while (name.find()) values.add(name.group(1));
            if (values.size() != (variable.equals("v_expected_constraints") ? 147 : 22))
                throw new SQLException("Approved V18 inventory incomplete");
            return values;
        } catch (IOException e) { throw new SQLException("Approved V18 resource unreadable", e); }
    }

    public static void requireHistory(Connection c) throws SQLException {
        requireCount(c, "SELECT count(*) FROM public.flyway_schema_history", 18);
        requireCount(c, "SELECT count(*) FROM public.flyway_schema_history WHERE success "
                + "AND version ~ '^([1-9]|1[0-8])$' AND type='SQL'", 18);
        requireCount(c, "SELECT count(DISTINCT version) FROM public.flyway_schema_history WHERE success", 18);
    }

    static Set<String> names(Connection c, String sql) throws SQLException {
        Set<String> result = new TreeSet<>();
        try (Statement s = c.createStatement(); ResultSet rs = s.executeQuery(sql)) {
            while (rs.next()) result.add(rs.getString(1));
        }
        return result;
    }
    static void requireCount(Connection c, String sql, long expected) throws SQLException {
        try (Statement s = c.createStatement(); ResultSet rs = s.executeQuery(sql)) {
            rs.next(); if (rs.getLong(1) != expected) throw new SQLException("Schema postcondition failed");
        }
    }
}
