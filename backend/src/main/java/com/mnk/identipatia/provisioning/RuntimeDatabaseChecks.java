package com.mnk.identipatia.provisioning;

import com.mnk.identipatia.analysis.result.v2.ProtectionType;
import com.mnk.identipatia.guidance.service.ProtectionGuideContentHasher;
import com.mnk.identipatia.legal.service.LegalDocumentContentHasher;

import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.HashSet;
import java.util.Set;

/** Read-only invariants for both initial opening and later restarts. */
public final class RuntimeDatabaseChecks {
    private RuntimeDatabaseChecks() {}

    public static void requireContent(Connection c) throws SQLException {
        Set<String> counters = new HashSet<>(), active = new HashSet<>();
        try (Statement s = c.createStatement(); ResultSet rs = s.executeQuery(
                "SELECT \"VC_TIPO_PROTECCION\", \"NU_SIGUIENTE_VERSION\" FROM "
                + "\"USR_IDENTIPAT_IA\".\"TG_CONTADOR_VERSION_GUIA\"")) {
            while (rs.next()) {
                String type = rs.getString(1); long next = rs.getLong(2);
                if (!validType(type) || !counters.add(type) || next < 1) throw new SQLException("Guide counter invalid");
            }
        }
        if (counters.size() != ProtectionType.values().length) throw new SQLException("Guide counters incomplete");
        ProtectionGuideContentHasher hasher = new ProtectionGuideContentHasher();
        try (Statement s = c.createStatement(); ResultSet rs = s.executeQuery(
                "SELECT g.\"VC_TIPO_PROTECCION\", g.\"NU_VERSION\", g.\"VC_ESTADO\", "
                + "g.\"VC_DESCRIPCION_CORTA\", g.\"CL_CONTENIDO_PASOS_HTML\", "
                + "g.\"CH_HASH_CONTENIDO\", c.\"NU_SIGUIENTE_VERSION\" FROM "
                + "\"USR_IDENTIPAT_IA\".\"TC_GUIA_PROTECCION\" g JOIN "
                + "\"USR_IDENTIPAT_IA\".\"TG_CONTADOR_VERSION_GUIA\" c USING (\"VC_TIPO_PROTECCION\")")) {
            while (rs.next()) {
                String type = rs.getString(1); long version = rs.getLong(2);
                if (!validType(type) || version < 1 || rs.getLong(7) <= version
                        || !hasher.sha256(ProtectionType.valueOf(type), rs.getString(4), rs.getString(5))
                        .equals(rs.getString(6))) throw new SQLException("Guide content or counter invalid");
                if ("ACTIVE".equals(rs.getString(3)) && !active.add(type))
                    throw new SQLException("Multiple active guides");
            }
        }
        if (!active.equals(counters)) throw new SQLException("Active guides incomplete");
        try (Statement s = c.createStatement(); ResultSet rs = s.executeQuery(
                "SELECT \"CL_CONTENIDO\", \"CH_HASH_CONTENIDO\" FROM "
                + "\"USR_IDENTIPAT_IA\".\"TG_AVISO_REPORTE\" WHERE \"VC_ESTADO\"='ACTIVE'")) {
            if (!rs.next() || !BootstrapManifest.sha(rs.getString(1).getBytes(StandardCharsets.UTF_8))
                    .equals(rs.getString(2)) || rs.next()) throw new SQLException("Active report disclaimer invalid");
        }
        try (Statement s = c.createStatement(); ResultSet rs = s.executeQuery(
                "SELECT d.\"VC_TITULO\", d.\"CL_CONTENIDO_HTML\", d.\"CH_HASH_CONTENIDO\", "
                + "h.\"CH_HASH_CONTENIDO\", h.\"VC_TITULO\", h.\"CL_CONTENIDO_HTML\" FROM "
                + "\"USR_IDENTIPAT_IA\".\"TG_DOCUMENTO_LEGAL\" d JOIN "
                + "\"USR_IDENTIPAT_IA\".\"TH_DOCUMENTO_LEGAL\" h "
                + "ON h.\"CH_HASH_CONTENIDO\"=d.\"CH_HASH_CONTENIDO\"")) {
            if (!rs.next() || !new LegalDocumentContentHasher().sha256(rs.getString(1), rs.getString(2))
                    .equals(rs.getString(3)) || !rs.getString(1).equals(rs.getString(5))
                    || !rs.getString(2).equals(rs.getString(6)) || rs.next())
                throw new SQLException("Legal singleton or history invalid");
        }
        try (Statement s = c.createStatement(); ResultSet rs = s.executeQuery(
                "SELECT count(*) FROM \"USR_IDENTIPAT_IA\".\"TM_USUARIO\" "
                + "WHERE \"VC_TIPO_USUARIO\"='ADMIN' AND \"VC_ESTADO\"='A' "
                + "AND \"VC_CLAVE\" IS NOT NULL")) {
            rs.next(); if (rs.getLong(1) < 1) throw new SQLException("Active ADMIN missing");
        }
    }
    private static boolean validType(String value) {
        try { ProtectionType.valueOf(value); return true; }
        catch (IllegalArgumentException | NullPointerException e) { return false; }
    }

    public static void requireRuntimeRights(Connection c, String role) throws SQLException {
        try (java.sql.PreparedStatement p = c.prepareStatement(
                "SELECT rolcanlogin, rolsuper, rolcreatedb, rolcreaterole, rolreplication, rolbypassrls "
                + "FROM pg_roles WHERE rolname=?")) {
            p.setString(1, role);
            try (ResultSet rs = p.executeQuery()) {
                if (!rs.next() || !rs.getBoolean(1) || rs.getBoolean(2) || rs.getBoolean(3)
                        || rs.getBoolean(4) || rs.getBoolean(5) || rs.getBoolean(6))
                    throw new SQLException("Runtime role attributes invalid");
            }
        }
        try (java.sql.PreparedStatement p = c.prepareStatement(
                "SELECT count(*) FROM pg_auth_members m JOIN pg_roles r ON r.oid=m.member WHERE r.rolname=?")) {
            p.setString(1, role);
            try (ResultSet rs = p.executeQuery()) {
                rs.next(); if (rs.getLong(1) != 0) throw new SQLException("Runtime role membership invalid");
            }
        }
        try (java.sql.PreparedStatement p = c.prepareStatement(
                "SELECT (SELECT count(*) FROM pg_database WHERE datname=current_database() AND "
                + "datdba=(SELECT oid FROM pg_roles WHERE rolname=?)) + "
                + "(SELECT count(*) FROM pg_namespace WHERE nspname IN ('public','USR_IDENTIPAT_IA') "
                + "AND nspowner=(SELECT oid FROM pg_roles WHERE rolname=?)) + "
                + "(SELECT count(*) FROM pg_class WHERE relnamespace IN ('public'::regnamespace, "
                + "'\"USR_IDENTIPAT_IA\"'::regnamespace) AND "
                + "relowner=(SELECT oid FROM pg_roles WHERE rolname=?))")) {
            p.setString(1, role); p.setString(2, role); p.setString(3, role);
            try (ResultSet rs = p.executeQuery()) {
                rs.next(); if (rs.getLong(1) != 0) throw new SQLException("Runtime owns database objects");
            }
        }
        try (java.sql.PreparedStatement p = c.prepareStatement(
                "SELECT has_database_privilege(?, current_database(), 'CONNECT'), "
                + "has_database_privilege(?, current_database(), 'TEMP'), "
                + "has_database_privilege(?, current_database(), 'CREATE')")) {
            p.setString(1, role); p.setString(2, role); p.setString(3, role);
            try (ResultSet rs = p.executeQuery()) {
                rs.next(); if (!rs.getBoolean(1) || rs.getBoolean(2) || rs.getBoolean(3))
                    throw new SQLException("Runtime database privilege mismatch");
            }
        }
        for (var entry : PrivilegePlan.TABLE_RIGHTS.entrySet()) for (PrivilegePlan.Right right : PrivilegePlan.Right.values()) {
            String table = "\"USR_IDENTIPAT_IA\".\"" + entry.getKey() + "\"";
            try (java.sql.PreparedStatement p = c.prepareStatement("SELECT has_table_privilege(?, ?, ?)")) {
                p.setString(1, role); p.setString(2, table); p.setString(3, right.name());
                try (ResultSet rs = p.executeQuery()) {
                    rs.next(); if (rs.getBoolean(1) != entry.getValue().contains(right))
                        throw new SQLException("Runtime table privilege mismatch");
                }
            }
        }
        try (java.sql.PreparedStatement p = c.prepareStatement(
                "SELECT has_schema_privilege(current_user, 'public', 'USAGE'), "
                + "has_schema_privilege(current_user, ?::text, 'USAGE'), "
                + "has_schema_privilege(current_user, 'public', 'CREATE'), "
                + "has_schema_privilege(current_user, ?::text, 'CREATE'), "
                + "has_table_privilege(current_user, 'public.flyway_schema_history', 'SELECT'), "
                + "has_table_privilege(current_user, 'public.flyway_schema_history', 'INSERT'), "
                + "has_table_privilege(current_user, 'public.flyway_schema_history', 'UPDATE'), "
                + "has_table_privilege(current_user, 'public.flyway_schema_history', 'DELETE')")) {
            p.setString(1, SchemaContract.SCHEMA);
            p.setString(2, SchemaContract.SCHEMA);
            try (ResultSet rs = p.executeQuery()) {
                rs.next(); if (!rs.getBoolean(1) || !rs.getBoolean(2) || rs.getBoolean(3)
                        || rs.getBoolean(4) || !rs.getBoolean(5) || rs.getBoolean(6) || rs.getBoolean(7)
                        || rs.getBoolean(8))
                    throw new SQLException("Runtime schema/history privilege mismatch");
            }
        }
        for (String seq : SchemaContract.SEQUENCES) {
            try (java.sql.PreparedStatement p = c.prepareStatement("SELECT has_sequence_privilege(?, ?, 'USAGE'), "
                    + "has_sequence_privilege(?, ?, 'UPDATE')")) {
                String name = "\"USR_IDENTIPAT_IA\".\"" + seq + "\"";
                p.setString(1, role); p.setString(2, name); p.setString(3, role); p.setString(4, name);
                try (ResultSet rs = p.executeQuery()) {
                    rs.next(); if (!rs.getBoolean(1) || rs.getBoolean(2))
                        throw new SQLException("Runtime sequence privilege mismatch");
                }
            }
        }
    }
}
