package com.mnk.identipatia.provisioning;

import org.flywaydb.core.Flyway;
import org.flywaydb.core.api.MigrationInfo;
import org.flywaydb.core.api.MigrationState;
import org.flywaydb.core.api.configuration.FluentConfiguration;

import javax.sql.DataSource;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.Instant;
import java.util.Map;

/** One-shot creation. Failure leaves the destination closed for operator inspection. */
public final class ProvisioningRunner {
    private final ProvisioningTarget target;
    private final DataSource control, migrator;

    public ProvisioningRunner(ProvisioningTarget target, DataSource control, DataSource migrator) {
        this.target = target; this.control = control; this.migrator = migrator;
    }

    public Receipt create() throws SQLException {
        try (Connection maintenance = control.getConnection()) {
            requireMaintenance(maintenance);
            // Session-scoped cooperative lock is held through all migration and verification steps.
            try (PreparedStatement lock = maintenance.prepareStatement(
                    "SELECT pg_advisory_lock(hashtextextended(?, 0))")) {
                lock.setString(1, target.database()); lock.execute();
            }
            try {
                requireAbsent(maintenance);
                String db = ProvisioningTarget.identifier(target.database());
                String owner = ProvisioningTarget.identifier(target.migratorRole());
                // CREATE DATABASE is nontransactional. A failed later step is never retried in place.
                try (Statement s = maintenance.createStatement()) {
                    s.execute("CREATE DATABASE " + db + " WITH TEMPLATE template0 OWNER " + owner
                            + " ALLOW_CONNECTIONS false");
                    s.execute("REVOKE ALL ON DATABASE " + db + " FROM PUBLIC");
                    s.execute("GRANT CONNECT ON DATABASE " + db + " TO " + owner);
                    s.execute("ALTER DATABASE " + db + " WITH ALLOW_CONNECTIONS true");
                }
                long oid = requireOnlyMigrator(maintenance);
                try (Connection c = migrator.getConnection()) {
                    DbIdentity identity = DbIdentity.read(c);
                    identity.require(target, target.migratorRole(), oid);
                    SchemaContract.requireFresh(c);
                    String started = identity.databaseTime().toString();
                    DataSource bound = new BoundFlywayDataSource(migrator, target, oid, started);
                    Flyway flyway = flywayOptions().dataSource(bound).load();
                    MigrationInfo[] pending = flyway.info().all();
                    try { MigrationIntegrity.require(pending); }
                    catch (java.io.IOException e) { throw new SQLException("Migration integrity failed", e); }
                    for (int i = 0; i < 18; i++) {
                        if (!Integer.toString(i + 1).equals(pending[i].getVersion().getVersion())
                                || pending[i].getState() != MigrationState.PENDING)
                            throw new SQLException("Migration resource inventory differs");
                    }
                    flyway.migrate();
                    flyway.validate();
                    for (MigrationInfo info : flyway.info().all())
                        if (info.getState() != MigrationState.SUCCESS) throw new SQLException("Flyway history incomplete");
                    SchemaContract.requireMigrated(c, true);
                    SchemaContract.requireMigratorOwnership(c, target.migratorRole());
                    return new Receipt(target.operationId(), target.environment(), target.database(), oid,
                            identity.address(), identity.port(), identity.databaseTime());
                }
            } finally {
                try (PreparedStatement unlock = maintenance.prepareStatement(
                        "SELECT pg_advisory_unlock(hashtextextended(?, 0))")) {
                    unlock.setString(1, target.database()); unlock.execute();
                }
            }
        }
    }

    public static FluentConfiguration flywayOptions() {
        return Flyway.configure().locations("classpath:db/migration")
                .defaultSchema("public").schemas("public").table("flyway_schema_history")
                .validateOnMigrate(true).baselineOnMigrate(false).cleanDisabled(true)
                // The history connection must not retain a transaction lock on the table V18 alters.
                .configuration(Map.of("flyway.postgresql.transactional.lock", "false"))
                .outOfOrder(false).target("18");
    }

    private void requireMaintenance(Connection c) throws SQLException {
        try (Statement s = c.createStatement(); ResultSet rs = s.executeQuery(
                "SELECT current_database(), session_user, current_setting('server_version_num')::int, "
                + "pg_is_in_recovery(), inet_server_addr()::text, inet_server_port(), "
                + "current_user=session_user, "
                + "(SELECT rolsuper FROM pg_roles WHERE rolname=session_user)")) {
            rs.next();
            if (!target.maintenanceDatabase().equals(rs.getString(1))
                    || !target.controlRole().equals(rs.getString(2)) || rs.getInt(3) < 160000
                    || rs.getInt(3) >= 170000 || rs.getBoolean(4)
                    || !target.expectedServerAddress().equals(rs.getString(5)) || target.port() != rs.getInt(6)
                    || !rs.getBoolean(7) || !rs.getBoolean(8))
                throw new SQLException("Maintenance target mismatch");
        }
    }
    private void requireAbsent(Connection c) throws SQLException {
        try (PreparedStatement p = c.prepareStatement("SELECT count(*) FROM pg_database WHERE datname=?")) {
            p.setString(1, target.database());
            try (ResultSet rs = p.executeQuery()) {
                rs.next(); if (rs.getLong(1) != 0) throw new SQLException("Destination already exists");
            }
        }
    }
    private long requireOnlyMigrator(Connection c) throws SQLException {
        try (PreparedStatement p = c.prepareStatement(
                "SELECT d.oid, d.datdba=(SELECT oid FROM pg_roles WHERE rolname=?), "
                + "EXISTS (SELECT 1 FROM aclexplode(d.datacl) a WHERE a.grantee=0 "
                + "AND a.privilege_type IN ('CONNECT','TEMPORARY','CREATE')), "
                + "(SELECT count(*) FROM pg_stat_activity WHERE datid=d.oid), "
                + "(SELECT count(*) FROM aclexplode(d.datacl) a WHERE a.grantee<>0 "
                + "AND a.grantee<>(SELECT oid FROM pg_roles WHERE rolname=?)) "
                + "FROM pg_database d WHERE d.datname=?")) {
            p.setString(1, target.migratorRole()); p.setString(2, target.migratorRole());
            p.setString(3, target.database());
            try (ResultSet rs = p.executeQuery()) {
                if (!rs.next() || !rs.getBoolean(2) || rs.getBoolean(3) || rs.getLong(4) != 0
                        || rs.getLong(5) != 0)
                    throw new SQLException("Destination not isolated");
                return rs.getLong(1);
            }
        }
    }
    public record Receipt(java.util.UUID operationId, String environment, String database, long oid,
            String address, int port, Instant startedAt) {}
}
