package com.mnk.identipatia.provisioning;

import org.junit.jupiter.api.Test;
import org.springframework.mock.env.MockEnvironment;
import org.springframework.core.env.MapPropertySource;

import java.util.Map;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.Statement;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.*;

class RuntimeGateTest {
    @Test void missingAuthorizationFailsBeforeDatabaseOrSpringStartup() {
        assertThrows(IllegalStateException.class, () -> RuntimeGate.requireReady(new MockEnvironment()));
        assertThrows(IllegalStateException.class, () -> RuntimeGate.requireReady(new MockEnvironment()
                .withProperty("IDENTIPAT_OPEN_AUTH_PATH", "nonexistent")
                .withProperty("IDENTIPAT_OPEN_AUTH_SHA256", "wrong")));
    }

    @Test void effectiveSpringOverrideWinsOverDbEnvironmentInputs() {
        MockEnvironment env = new MockEnvironment()
                .withProperty("spring.datasource.driver-class-name", "org.postgresql.Driver")
                .withProperty("spring.datasource.url", "${DB_URL}")
                .withProperty("spring.datasource.username", "${DB_USER}")
                .withProperty("spring.datasource.password", "${DB_PASSWORD}")
                .withProperty("DB_URL", "jdbc:postgresql://192.0.2.10:5432/original")
                .withProperty("DB_USER", "original_role")
                .withProperty("DB_PASSWORD", "original-secret");
        env.getPropertySources().addFirst(new MapPropertySource("commandLine", Map.of(
                "spring.datasource.url", "jdbc:postgresql://192.0.2.11:5432/override",
                "spring.datasource.username", "override_role",
                "spring.datasource.password", "override-secret")));
        var actual = RuntimeGate.dataSourceSettings(env);
        assertEquals("jdbc:postgresql://192.0.2.11:5432/override", actual.url());
        assertEquals("override_role", actual.username());
        assertEquals("override-secret", actual.password());
    }

    @Test void alternateHikariDestinationOrIdentityFailsClosed() {
        for (String key : new String[]{"spring.datasource.hikari.jdbc-url",
                "spring.datasource.hikari.username", "spring.datasource.hikari.password",
                "spring.datasource.hikari.connection-init-sql"}) {
            var env = new MockEnvironment()
                    .withProperty("spring.datasource.driver-class-name", "org.postgresql.Driver")
                    .withProperty("spring.datasource.url", "jdbc:postgresql://192.0.2.10:5432/approved")
                    .withProperty("spring.datasource.username", "runtime")
                    .withProperty("spring.datasource.password", "synthetic")
                    .withProperty(key, "different");
            assertThrows(IllegalStateException.class, () -> RuntimeGate.dataSourceSettings(env), key);
        }
        var driverProps = new MockEnvironment()
                .withProperty("spring.datasource.driver-class-name", "org.postgresql.Driver")
                .withProperty("spring.datasource.url", "jdbc:postgresql://192.0.2.10:5432/approved")
                .withProperty("spring.datasource.username", "runtime")
                .withProperty("spring.datasource.password", "synthetic")
                .withProperty("spring.datasource.hikari.data-source-properties.user", "other");
        assertThrows(IllegalStateException.class, () -> RuntimeGate.dataSourceSettings(driverProps));
    }

    @Test void rejectsInvalidDatasourceDriverBeforeConnecting() {
        var env = new MockEnvironment()
                .withProperty("spring.datasource.driver-class-name", "org.h2.Driver")
                .withProperty("spring.datasource.url", "jdbc:postgresql://192.0.2.10:5432/approved")
                .withProperty("spring.datasource.username", "runtime")
                .withProperty("spring.datasource.password", "synthetic");
        assertThrows(IllegalStateException.class, () -> RuntimeGate.dataSourceSettings(env));
    }

    @Test void invalidGuideCounterFailsBeforeOtherContentChecks() throws Exception {
        Connection c = mock(Connection.class);
        Statement s = mock(Statement.class);
        ResultSet rs = mock(ResultSet.class);
        when(c.createStatement()).thenReturn(s);
        when(s.executeQuery(anyString())).thenReturn(rs);
        when(rs.next()).thenReturn(true);
        when(rs.getString(1)).thenReturn("UNKNOWN_TYPE");
        assertThrows(java.sql.SQLException.class, () -> RuntimeDatabaseChecks.requireContent(c));
        verify(s, times(1)).executeQuery(anyString());
    }

    @Test void elevatedRuntimeRoleFailsBeforePermissionChecks() throws Exception {
        Connection c = mock(Connection.class);
        PreparedStatement p = mock(PreparedStatement.class);
        ResultSet rs = mock(ResultSet.class);
        when(c.prepareStatement(anyString())).thenReturn(p);
        when(p.executeQuery()).thenReturn(rs);
        when(rs.next()).thenReturn(true);
        when(rs.getBoolean(1)).thenReturn(true);
        when(rs.getBoolean(2)).thenReturn(true);
        assertThrows(java.sql.SQLException.class,
                () -> RuntimeDatabaseChecks.requireRuntimeRights(c, "runtime"));
        verify(c, times(1)).prepareStatement(anyString());
    }
}
