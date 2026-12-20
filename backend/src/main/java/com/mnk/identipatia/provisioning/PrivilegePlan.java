package com.mnk.identipatia.provisioning;

import javax.sql.DataSource;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Future platform operation. No account is created and CONNECT remains blocked until open(). */
public final class PrivilegePlan {
    public enum Right { SELECT, INSERT, UPDATE, DELETE }
    public static final Map<String, EnumSet<Right>> TABLE_RIGHTS = rights();
    private final ProvisioningTarget target;
    private final DataSource migrator;

    public PrivilegePlan(ProvisioningTarget target, DataSource migrator) {
        this.target = target; this.migrator = migrator;
    }

    private static Map<String, EnumSet<Right>> rights() {
        Map<String, EnumSet<Right>> m = new LinkedHashMap<>();
        m.put("TM_USUARIO", set(Right.INSERT, Right.UPDATE, Right.DELETE));
        m.put("TE_SESION_ESTANDAR", set(Right.INSERT, Right.UPDATE));
        m.put("TH_EVENTO_CONSENTIMIENTO", set(Right.INSERT));
        m.put("TT_ANALISIS", set(Right.INSERT, Right.UPDATE));
        m.put("TT_ENTRADA_ANALISIS", set(Right.INSERT));
        m.put("TE_INVOCACION_IA", set(Right.INSERT, Right.UPDATE));
        m.put("TT_RESULTADO_ANALISIS", set(Right.INSERT));
        m.put("TG_AVISO_REPORTE", set(Right.INSERT, Right.UPDATE));
        m.put("TT_CONTEXTO_REPORTE", set(Right.INSERT));
        m.put("TG_CONTADOR_VERSION_GUIA", set(Right.UPDATE));
        m.put("TC_GUIA_PROTECCION", set(Right.INSERT, Right.UPDATE));
        m.put("TE_VISUALIZACION_GUIA", set(Right.INSERT));
        m.put("TH_DOCUMENTO_LEGAL", set(Right.INSERT));
        m.put("TG_DOCUMENTO_LEGAL", set(Right.INSERT, Right.UPDATE));
        m.put("TH_ACEPTACION_TERMINOS", set(Right.INSERT));
        m.put("TT_ADMISION_ANALISIS", set(Right.INSERT, Right.UPDATE));
        m.put("TE_IDEMPOTENCIA_ANALISIS", set(Right.INSERT, Right.UPDATE, Right.DELETE));
        m.put("TT_DOCUMENTO_PDF_ANALISIS", set(Right.INSERT, Right.DELETE));
        m.put("TT_DOCUMENTO_IMAGEN_ANALISIS", set(Right.INSERT, Right.DELETE));
        if (!m.keySet().equals(SchemaContract.TABLES)) throw new IllegalStateException("Privilege inventory differs");
        return Map.copyOf(m);
    }
    private static EnumSet<Right> set(Right... extra) {
        EnumSet<Right> set = EnumSet.of(Right.SELECT);
        set.addAll(List.of(extra)); return set;
    }

    public List<String> preparationSql() {
        String runtime = ProvisioningTarget.identifier(target.runtimeRole());
        List<String> sql = new ArrayList<>();
        sql.add("REVOKE ALL ON SCHEMA public FROM PUBLIC");
        sql.add("REVOKE ALL ON SCHEMA \"USR_IDENTIPAT_IA\" FROM PUBLIC");
        sql.add("REVOKE ALL ON ALL TABLES IN SCHEMA public FROM PUBLIC");
        sql.add("REVOKE ALL ON ALL TABLES IN SCHEMA \"USR_IDENTIPAT_IA\" FROM PUBLIC");
        sql.add("REVOKE ALL ON ALL SEQUENCES IN SCHEMA \"USR_IDENTIPAT_IA\" FROM PUBLIC");
        sql.add("ALTER DEFAULT PRIVILEGES FOR ROLE " + ProvisioningTarget.identifier(target.migratorRole())
                + " IN SCHEMA public REVOKE ALL ON TABLES FROM PUBLIC");
        sql.add("ALTER DEFAULT PRIVILEGES FOR ROLE " + ProvisioningTarget.identifier(target.migratorRole())
                + " IN SCHEMA \"USR_IDENTIPAT_IA\" REVOKE ALL ON TABLES FROM PUBLIC");
        sql.add("ALTER DEFAULT PRIVILEGES FOR ROLE " + ProvisioningTarget.identifier(target.migratorRole())
                + " IN SCHEMA \"USR_IDENTIPAT_IA\" REVOKE ALL ON SEQUENCES FROM PUBLIC");
        sql.add("REVOKE ALL ON SCHEMA public, \"USR_IDENTIPAT_IA\" FROM " + runtime);
        sql.add("REVOKE ALL ON ALL TABLES IN SCHEMA public FROM " + runtime);
        sql.add("REVOKE ALL ON ALL TABLES IN SCHEMA \"USR_IDENTIPAT_IA\" FROM " + runtime);
        sql.add("REVOKE ALL ON ALL SEQUENCES IN SCHEMA \"USR_IDENTIPAT_IA\" FROM " + runtime);
        sql.add("GRANT USAGE ON SCHEMA public, \"USR_IDENTIPAT_IA\" TO " + runtime);
        sql.add("GRANT SELECT ON TABLE public.flyway_schema_history TO " + runtime);
        for (var entry : TABLE_RIGHTS.entrySet()) {
            sql.add("GRANT " + String.join(", ", entry.getValue().stream().map(Enum::name).sorted().toList())
                    + " ON TABLE \"USR_IDENTIPAT_IA\".\"" + entry.getKey() + "\" TO " + runtime);
        }
        sql.add("GRANT USAGE ON SEQUENCE \"USR_IDENTIPAT_IA\".\"SEQ_TM_USUARIO_NU_ID_USUARIO\" TO " + runtime);
        sql.add("GRANT USAGE ON SEQUENCE \"USR_IDENTIPAT_IA\".\"SEQ_TG_AVISO_REP_NU_VERSION\" TO " + runtime);
        return List.copyOf(sql);
    }

    public void prepare(ProvisioningRunner.Receipt receipt) throws SQLException {
        requireReceipt(receipt);
        try (Connection c = migrator.getConnection()) {
            DbIdentity.read(c).require(target, target.migratorRole(), receipt.oid());
            SchemaContract.requireMigrated(c, false);
            requireSafeRuntimeRole(c);
            c.setAutoCommit(false);
            try {
                for (String sql : preparationSql()) try (Statement s = c.createStatement()) { s.execute(sql); }
                requireRights(c, false);
                c.commit();
            } catch (Exception failure) {
                c.rollback();
                if (failure instanceof SQLException sql) throw sql;
                throw new SQLException("Privilege preparation failed", failure);
            }
        }
    }

    public void open(ProvisioningRunner.Receipt receipt, OpenAuthorization authorization,
            BootstrapManifest manifest, byte[] rawManifest, String approvedManifestSha256,
            char[] initialPassword) throws SQLException {
        requireReceipt(receipt);
        authorization.require(target, receipt, approvedManifestSha256);
        new BootstrapRunner(target, migrator,
                com.mnk.identipatia.audit.TechnicalIdentityProvider.fromEnvironment(),
                java.time.Clock.systemUTC()).verify(receipt, manifest, rawManifest,
                        approvedManifestSha256, initialPassword);
        try (Connection c = migrator.getConnection()) {
            DbIdentity.read(c).require(target, target.migratorRole(), receipt.oid());
            SchemaContract.requireMigrated(c, false);
            requireSafeRuntimeRole(c);
            requireRights(c, false);
            RuntimeDatabaseChecks.requireContent(c);
            if (activeOtherSessions(c) != 0) throw new SQLException("Unexpected sessions before opening");
            c.setAutoCommit(false);
            try {
                try (Statement s = c.createStatement()) {
                    s.execute("GRANT CONNECT ON DATABASE " + ProvisioningTarget.identifier(target.database())
                            + " TO " + ProvisioningTarget.identifier(target.runtimeRole()));
                }
                requireRights(c, true);
                c.commit();
            } catch (Exception failure) {
                c.rollback();
                if (failure instanceof SQLException sql) throw sql;
                throw new SQLException("Opening failed", failure);
            }
        }
    }

    private void requireReceipt(ProvisioningRunner.Receipt receipt) {
        if (receipt == null || !target.operationId().equals(receipt.operationId())
                || !target.environment().equals(receipt.environment())
                || !target.database().equals(receipt.database()) || receipt.oid() <= 0
                || !target.expectedServerAddress().equals(receipt.address()) || target.port() != receipt.port()
                || receipt.startedAt() == null)
            throw new IllegalArgumentException("Receipt does not match original provision");
    }

    private long activeOtherSessions(Connection c) throws SQLException {
        try (Statement s = c.createStatement(); ResultSet rs = s.executeQuery(
                "SELECT count(*) FROM pg_stat_activity WHERE datname=current_database() "
                + "AND pid<>pg_backend_pid() AND usename<>session_user")) {
            rs.next(); return rs.getLong(1);
        }
    }

    private void requireSafeRuntimeRole(Connection c) throws SQLException {
        try (PreparedStatement p = c.prepareStatement("SELECT rolcanlogin, rolsuper, rolcreatedb, rolcreaterole, "
                + "rolreplication, rolbypassrls FROM pg_roles WHERE rolname=?")) {
            p.setString(1, target.runtimeRole());
            try (ResultSet rs = p.executeQuery()) {
                if (!rs.next() || !rs.getBoolean(1) || rs.getBoolean(2) || rs.getBoolean(3)
                        || rs.getBoolean(4) || rs.getBoolean(5) || rs.getBoolean(6))
                    throw new SQLException("Runtime role is privileged or absent");
            }
        }
        try (PreparedStatement p = c.prepareStatement("SELECT count(*) FROM pg_auth_members m "
                + "JOIN pg_roles r ON r.oid=m.member WHERE r.rolname=?")) {
            p.setString(1, target.runtimeRole());
            try (ResultSet rs = p.executeQuery()) {
                rs.next(); if (rs.getLong(1) != 0) throw new SQLException("Runtime role inherits memberships");
            }
        }
        try (PreparedStatement p = c.prepareStatement("SELECT count(*) FROM pg_class x "
                + "WHERE x.relowner=(SELECT oid FROM pg_roles WHERE rolname=?) AND x.relnamespace IN "
                + "('public'::regnamespace, '\"USR_IDENTIPAT_IA\"'::regnamespace)")) {
            p.setString(1, target.runtimeRole());
            try (ResultSet rs = p.executeQuery()) {
                rs.next(); if (rs.getLong(1) != 0) throw new SQLException("Runtime owns objects");
            }
        }
        try (PreparedStatement p = c.prepareStatement("SELECT count(*) FROM pg_database "
                + "WHERE datname=current_database() AND datdba=(SELECT oid FROM pg_roles WHERE rolname=?)")) {
            p.setString(1, target.runtimeRole());
            try (ResultSet rs = p.executeQuery()) {
                rs.next(); if (rs.getLong(1) != 0) throw new SQLException("Runtime owns database");
            }
        }
        try (PreparedStatement p = c.prepareStatement("SELECT count(*) FROM pg_namespace n "
                + "WHERE n.nspname IN ('public','USR_IDENTIPAT_IA') "
                + "AND n.nspowner=(SELECT oid FROM pg_roles WHERE rolname=?)")) {
            p.setString(1, target.runtimeRole());
            try (ResultSet rs = p.executeQuery()) {
                rs.next(); if (rs.getLong(1) != 0) throw new SQLException("Runtime owns schema");
            }
        }
    }

    void requireRights(Connection c, boolean opened) throws SQLException {
        try (PreparedStatement p = c.prepareStatement("SELECT has_database_privilege(?, current_database(), 'CONNECT'), "
                + "has_database_privilege(?, current_database(), 'TEMP'), "
                + "has_database_privilege(?, current_database(), 'CREATE')")) {
            p.setString(1, target.runtimeRole());
            p.setString(2, target.runtimeRole()); p.setString(3, target.runtimeRole());
            try (ResultSet rs = p.executeQuery()) {
                rs.next(); if (rs.getBoolean(1) != opened || rs.getBoolean(2) || rs.getBoolean(3))
                    throw new SQLException("Database privilege differs");
            }
        }
        for (var entry : TABLE_RIGHTS.entrySet()) for (Right right : Right.values()) {
            try (PreparedStatement p = c.prepareStatement("SELECT has_table_privilege(?, ?, ?)")) {
                p.setString(1, target.runtimeRole()); p.setString(2, q(entry.getKey()));
                p.setString(3, right.name());
                try (ResultSet rs = p.executeQuery()) {
                    rs.next(); if (rs.getBoolean(1) != entry.getValue().contains(right))
                        throw new SQLException("Table privilege differs");
                }
            }
        }
        try (PreparedStatement p = c.prepareStatement("SELECT has_schema_privilege(?, 'public', 'USAGE'), "
                + "has_schema_privilege(?, ?::text, 'USAGE'), "
                + "has_schema_privilege(?, 'public', 'CREATE'), "
                + "has_schema_privilege(?, ?::text, 'CREATE'), "
                + "has_table_privilege(?, 'public.flyway_schema_history', 'SELECT'), "
                + "has_table_privilege(?, 'public.flyway_schema_history', 'INSERT'), "
                + "has_table_privilege(?, 'public.flyway_schema_history', 'UPDATE'), "
                + "has_table_privilege(?, 'public.flyway_schema_history', 'DELETE')")) {
            // Schema lookup takes a catalog name. Relation lookups below use qualified SQL names.
            for (int i = 1; i <= 10; i++) {
                p.setString(i, i == 3 || i == 6 ? SchemaContract.SCHEMA : target.runtimeRole());
            }
            try (ResultSet rs = p.executeQuery()) {
                rs.next(); if (!rs.getBoolean(1) || !rs.getBoolean(2) || rs.getBoolean(3)
                        || rs.getBoolean(4) || !rs.getBoolean(5) || rs.getBoolean(6)
                        || rs.getBoolean(7) || rs.getBoolean(8))
                    throw new SQLException("Schema or history privilege differs");
            }
        }
        for (String sequence : SchemaContract.SEQUENCES) {
            try (PreparedStatement p = c.prepareStatement("SELECT has_sequence_privilege(?, ?, 'USAGE'), "
                    + "has_sequence_privilege(?, ?, 'UPDATE')")) {
                String name = q(sequence);
                p.setString(1, target.runtimeRole()); p.setString(2, name);
                p.setString(3, target.runtimeRole()); p.setString(4, name);
                try (ResultSet rs = p.executeQuery()) {
                    rs.next(); if (!rs.getBoolean(1) || rs.getBoolean(2))
                        throw new SQLException("Sequence privilege differs");
                }
            }
        }
    }
    private static String q(String table) { return "\"USR_IDENTIPAT_IA\".\"" + table + "\""; }

    public record OpenAuthorization(java.util.UUID operationId, String environment, String database,
            long oid, String address, int port, String runtimeRole, String bootstrapManifestSha256,
            String approvalReference) {
        public void require(ProvisioningTarget target, ProvisioningRunner.Receipt receipt,
                String approvedManifestSha256) {
            if (!target.operationId().equals(operationId) || !target.environment().equals(environment)
                    || !target.database().equals(database) || receipt.oid() != oid
                    || !receipt.operationId().equals(operationId)
                    || !receipt.environment().equals(environment)
                    || !receipt.database().equals(database)
                    || !target.expectedServerAddress().equals(address) || target.port() != port
                    || !target.runtimeRole().equals(runtimeRole)
                    || !java.util.Objects.equals(bootstrapManifestSha256, approvedManifestSha256)
                    || approvalReference == null || approvalReference.isBlank()
                    || approvalReference.equals(target.approvalReference()))
                throw new IllegalArgumentException("Distinct external opening authorization required");
        }
    }
}
