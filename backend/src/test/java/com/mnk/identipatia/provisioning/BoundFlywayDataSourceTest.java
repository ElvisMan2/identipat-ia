package com.mnk.identipatia.provisioning;

import org.junit.jupiter.api.Test;

import javax.sql.DataSource;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.Statement;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.*;

class BoundFlywayDataSourceTest {
    @Test void bindsEveryPhysicalConnectionAndClosesFailure() throws Exception {
        DataSource delegate = mock(DataSource.class);
        Connection a = connection(false), b = connection(false), bad = connection(true);
        when(delegate.getConnection()).thenReturn(a, b, bad);
        BoundFlywayDataSource bound = new BoundFlywayDataSource(delegate, ProvisioningTargetTest.target(),
                314, "2026-12-18T10:00:00Z");
        assertSame(a, bound.getConnection());
        assertSame(b, bound.getConnection());
        assertThrows(java.sql.SQLException.class, bound::getConnection);
        verify(bad).close();
        verify(a, times(6)).prepareStatement("SELECT pg_catalog.set_config(?, ?, false)");
        verify(b, times(6)).prepareStatement("SELECT current_setting(?)");
        verify(delegate, times(3)).getConnection();
    }

    @Test void wrongOidClosesBeforeAnyGucBinding() throws Exception {
        DataSource delegate = mock(DataSource.class);
        Connection c = connection(false);
        when(delegate.getConnection()).thenReturn(c);
        BoundFlywayDataSource bound = new BoundFlywayDataSource(delegate, ProvisioningTargetTest.target(),
                315, "2026-12-18T10:00:00Z");
        assertThrows(java.sql.SQLException.class, bound::getConnection);
        verify(c).close();
        verify(c, never()).prepareStatement(anyString());
    }

    private static Connection connection(boolean mismatch) throws Exception {
        Connection c = mock(Connection.class);
        when(c.getAutoCommit()).thenReturn(true);
        Statement identity = mock(Statement.class);
        ResultSet ids = mock(ResultSet.class);
        when(c.createStatement()).thenReturn(identity);
        when(identity.executeQuery(anyString())).thenReturn(ids);
        when(ids.next()).thenReturn(true);
        when(ids.getString(1)).thenReturn("identipat_e_new");
        when(ids.getLong(2)).thenReturn(314L);
        when(ids.getString(3)).thenReturn("192.0.2.10");
        when(ids.getInt(4)).thenReturn(5432);
        when(ids.getString(5)).thenReturn("identipat_migrator");
        when(ids.getInt(6)).thenReturn(160000);
        when(ids.getTimestamp(8)).thenReturn(Timestamp.from(Instant.parse("2026-12-18T10:00:00Z")));
        when(ids.getBoolean(9)).thenReturn(true);
        PreparedStatement set = mock(PreparedStatement.class), check = mock(PreparedStatement.class);
        ResultSet setResult = mock(ResultSet.class), checkResult = mock(ResultSet.class);
        when(c.prepareStatement("SELECT pg_catalog.set_config(?, ?, false)")).thenReturn(set);
        when(c.prepareStatement("SELECT current_setting(?)")).thenReturn(check);
        when(set.executeQuery()).thenReturn(setResult);
        when(check.executeQuery()).thenReturn(checkResult);
        when(setResult.next()).thenReturn(true);
        when(checkResult.next()).thenReturn(true);
        // The mismatch path is deliberately independent of a real pgjdbc connection.
        when(setResult.getString(1)).thenReturn(mismatch ? "wrong" : "NEW_ISOLATED_DB",
                "cc012d27-af8d-493b-9d65-8392ba3daf03", "identipat_e_new", "192.0.2.10",
                "5432", "2026-12-18T10:00:00Z");
        when(checkResult.getString(1)).thenReturn("NEW_ISOLATED_DB",
                "cc012d27-af8d-493b-9d65-8392ba3daf03", "identipat_e_new", "192.0.2.10",
                "5432", "2026-12-18T10:00:00Z");
        return c;
    }
}
