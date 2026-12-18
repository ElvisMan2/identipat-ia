package com.mnk.identipatia.provisioning;

import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.Instant;

public record DbIdentity(String database, long oid, String address, int port, String user,
        int serverVersion, boolean recovery, Instant databaseTime, boolean directRole) {
    public static DbIdentity read(Connection connection) throws SQLException {
        try (Statement statement = connection.createStatement(); ResultSet rs = statement.executeQuery(
                "SELECT current_database(), (SELECT oid FROM pg_database WHERE datname=current_database()), "
                + "inet_server_addr()::text, inet_server_port(), session_user, "
                + "current_setting('server_version_num')::int, pg_is_in_recovery(), clock_timestamp(), "
                + "current_user=session_user")) {
            if (!rs.next()) throw new SQLException("Database identity missing");
            return new DbIdentity(rs.getString(1), rs.getLong(2), rs.getString(3), rs.getInt(4),
                    rs.getString(5), rs.getInt(6), rs.getBoolean(7), rs.getTimestamp(8).toInstant(),
                    rs.getBoolean(9));
        }
    }

    public void require(ProvisioningTarget target, String role, long expectedOid) {
        if (!target.database().equals(database) || oid <= 0 || (expectedOid > 0 && oid != expectedOid)
                || !target.expectedServerAddress().equals(address) || target.port() != port
                || !role.equals(user) || serverVersion < 160000 || serverVersion >= 170000 || recovery
                || databaseTime == null || !directRole) throw new IllegalStateException("Database identity mismatch");
    }
}
