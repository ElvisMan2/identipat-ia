package com.mnk.identipatia.provisioning;

import org.junit.jupiter.api.Test;
import org.flywaydb.core.internal.database.postgresql.PostgreSQLConfigurationExtension;

import javax.sql.DataSource;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.Statement;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class ProvisioningRunnerTest {
    @Test void flywayUsesSessionAdvisoryLocksAndKeepsMigrationTransactions() {
        var config = ProvisioningRunner.flywayOptions();
        var postgres = config.getPluginRegister()
                .getPlugin(PostgreSQLConfigurationExtension.class);
        assertFalse(postgres.isTransactionalLock());
        assertTrue(config.isExecuteInTransaction());
    }

    @Test void flywayConfigurationIsExactBeforeAnyConnection() throws Exception {
        var config = ProvisioningRunner.flywayOptions();
        assertEquals("public", config.getDefaultSchema());
        assertArrayEquals(new String[]{"public"}, config.getSchemas());
        assertEquals("flyway_schema_history", config.getTable());
        assertEquals("18", config.getTarget().getVersion());
        assertTrue(config.isValidateOnMigrate());
        assertTrue(config.isCleanDisabled());
        assertFalse(config.isBaselineOnMigrate());
        assertFalse(config.isOutOfOrder());
    }
    @Test void existingDatabaseAbortsBeforeCreateOrFlyway() throws Exception {
        DataSource control = mock(DataSource.class), migrator = mock(DataSource.class);
        Connection maintenance = mock(Connection.class);
        when(control.getConnection()).thenReturn(maintenance);
        Statement identity = mock(Statement.class);
        ResultSet identityRows = mock(ResultSet.class);
        when(maintenance.createStatement()).thenReturn(identity);
        when(identity.executeQuery(anyString())).thenReturn(identityRows);
        when(identityRows.next()).thenReturn(true);
        when(identityRows.getString(1)).thenReturn("postgres");
        when(identityRows.getString(2)).thenReturn("platform_control");
        when(identityRows.getInt(3)).thenReturn(160000);
        when(identityRows.getString(5)).thenReturn("192.0.2.10");
        when(identityRows.getInt(6)).thenReturn(5432);
        when(identityRows.getBoolean(7)).thenReturn(true);
        when(identityRows.getBoolean(8)).thenReturn(true);
        PreparedStatement lock = mock(PreparedStatement.class), exists = mock(PreparedStatement.class),
                unlock = mock(PreparedStatement.class);
        ResultSet existing = mock(ResultSet.class);
        when(maintenance.prepareStatement(startsWith("SELECT pg_advisory_lock"))).thenReturn(lock);
        when(maintenance.prepareStatement(startsWith("SELECT count(*) FROM pg_database"))).thenReturn(exists);
        when(maintenance.prepareStatement(startsWith("SELECT pg_advisory_unlock"))).thenReturn(unlock);
        when(exists.executeQuery()).thenReturn(existing);
        when(existing.next()).thenReturn(true);
        when(existing.getLong(1)).thenReturn(1L);
        assertThrows(java.sql.SQLException.class,
                () -> new ProvisioningRunner(ProvisioningTargetTest.target(), control, migrator).create());
        verify(identity, never()).execute(startsWith("CREATE DATABASE"));
        verify(migrator, never()).getConnection();
        verify(unlock).execute();
    }
}
