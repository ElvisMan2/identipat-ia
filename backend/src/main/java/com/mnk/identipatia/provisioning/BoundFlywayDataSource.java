package com.mnk.identipatia.provisioning;

import javax.sql.DataSource;
import java.io.PrintWriter;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.SQLFeatureNotSupportedException;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.logging.Logger;

/** Every physical connection Flyway receives is bound and checked before delivery. */
public final class BoundFlywayDataSource implements DataSource {
    private final DataSource delegate;
    private final ProvisioningTarget target;
    private final long oid;
    private final String startedAt;

    public BoundFlywayDataSource(DataSource delegate, ProvisioningTarget target, long oid, String startedAt) {
        this.delegate = delegate;
        this.target = target;
        this.oid = oid;
        this.startedAt = startedAt;
    }

    @Override public Connection getConnection() throws SQLException { return bind(delegate.getConnection()); }
    @Override public Connection getConnection(String username, String password) throws SQLException {
        throw new SQLException("Flyway may only use the configured migrator credentials");
    }

    private Connection bind(Connection connection) throws SQLException {
        try {
            if (!connection.getAutoCommit()) throw new SQLException("Flyway connection must be outside a transaction for session binding");
            DbIdentity identity = DbIdentity.read(connection);
            identity.require(target, target.migratorRole(), oid);
            Map<String, String> values = new LinkedHashMap<>();
            values.put("identipat.provisioning_mode", "NEW_ISOLATED_DB");
            values.put("identipat.provisioning_id", target.operationId().toString());
            values.put("identipat.expected_database", identity.database());
            values.put("identipat.expected_server_addr", identity.address());
            values.put("identipat.expected_server_port", Integer.toString(identity.port()));
            values.put("identipat.provisioning_started_at", startedAt);
            for (var entry : values.entrySet()) {
                try (PreparedStatement set = connection.prepareStatement("SELECT pg_catalog.set_config(?, ?, false)")) {
                    set.setString(1, entry.getKey()); set.setString(2, entry.getValue());
                    try (ResultSet rs = set.executeQuery()) {
                        if (!rs.next() || !entry.getValue().equals(rs.getString(1))) throw new SQLException("GUC binding failed");
                    }
                }
                try (PreparedStatement check = connection.prepareStatement("SELECT current_setting(?)")) {
                    check.setString(1, entry.getKey());
                    try (ResultSet rs = check.executeQuery()) {
                        if (!rs.next() || !entry.getValue().equals(rs.getString(1))) throw new SQLException("GUC mismatch");
                    }
                }
            }
            DbIdentity.read(connection).require(target, target.migratorRole(), oid);
            return connection;
        } catch (Exception failure) {
            try { connection.close(); } catch (SQLException closeFailure) { failure.addSuppressed(closeFailure); }
            if (failure instanceof SQLException sql) throw sql;
            throw new SQLException("Flyway connection rejected", failure);
        }
    }

    @Override public PrintWriter getLogWriter() throws SQLException { return delegate.getLogWriter(); }
    @Override public void setLogWriter(PrintWriter writer) throws SQLException { delegate.setLogWriter(writer); }
    @Override public void setLoginTimeout(int seconds) throws SQLException { delegate.setLoginTimeout(seconds); }
    @Override public int getLoginTimeout() throws SQLException { return delegate.getLoginTimeout(); }
    @Override public Logger getParentLogger() throws SQLFeatureNotSupportedException { return delegate.getParentLogger(); }
    @Override public <T> T unwrap(Class<T> iface) throws SQLException { return delegate.unwrap(iface); }
    @Override public boolean isWrapperFor(Class<?> iface) throws SQLException { return delegate.isWrapperFor(iface); }
}
