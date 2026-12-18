package com.mnk.identipatia.provisioning;

import javax.sql.DataSource;
import java.io.PrintWriter;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.sql.SQLFeatureNotSupportedException;
import java.util.logging.Logger;

/** Single-role direct connections, never a runtime pool. */
public final class DriverDataSource implements DataSource {
    private final String url, user, password;
    public DriverDataSource(String url, String user, String password) {
        this.url = url; this.user = user; this.password = password;
    }
    @Override public Connection getConnection() throws SQLException { return DriverManager.getConnection(url, user, password); }
    @Override public Connection getConnection(String username, String secret) throws SQLException {
        throw new SQLException("Credential override forbidden");
    }
    @Override public PrintWriter getLogWriter() { return null; }
    @Override public void setLogWriter(PrintWriter writer) { throw new UnsupportedOperationException(); }
    @Override public void setLoginTimeout(int seconds) { throw new UnsupportedOperationException(); }
    @Override public int getLoginTimeout() { return 0; }
    @Override public Logger getParentLogger() throws SQLFeatureNotSupportedException { throw new SQLFeatureNotSupportedException(); }
    @Override public <T> T unwrap(Class<T> iface) throws SQLException { throw new SQLException("No unwrap"); }
    @Override public boolean isWrapperFor(Class<?> iface) { return false; }
}
