package com.mnk.identipatia.provisioning;

import org.junit.jupiter.api.Test;

import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.Statement;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.*;

class SchemaContractTest {
    @Test void rejectsPreexistingHistoryEvenWhenTablesHaveNoRows() throws Exception {
        Connection c = mock(Connection.class);
        Statement s = mock(Statement.class);
        ResultSet rs = mock(ResultSet.class);
        when(c.createStatement()).thenReturn(s);
        when(s.executeQuery(anyString())).thenReturn(rs);
        when(rs.next()).thenReturn(true);
        when(rs.getLong(1)).thenReturn(1L);
        assertThrows(java.sql.SQLException.class, () -> SchemaContract.requireFresh(c));
        verify(s, times(1)).executeQuery(anyString());
    }

    @Test void rejectsWrongTableInventoryBeforeBootstrap() throws Exception {
        Connection c = mock(Connection.class);
        Statement s = mock(Statement.class);
        ResultSet rs = mock(ResultSet.class);
        when(c.createStatement()).thenReturn(s);
        when(s.executeQuery(anyString())).thenReturn(rs);
        when(rs.next()).thenReturn(true, false);
        when(rs.getString(1)).thenReturn("unexpected_table");
        assertThrows(java.sql.SQLException.class, () -> SchemaContract.requireMigrated(c, true));
        verify(s, times(1)).executeQuery(anyString());
    }

    @Test void rejectsNonEmptyTablePostcondition() throws Exception {
        Connection c = mock(Connection.class);
        Statement s = mock(Statement.class);
        ResultSet rs = mock(ResultSet.class);
        when(c.createStatement()).thenReturn(s);
        when(s.executeQuery(anyString())).thenReturn(rs);
        when(rs.next()).thenReturn(true);
        when(rs.getLong(1)).thenReturn(1L);
        assertThrows(java.sql.SQLException.class, () -> SchemaContract.requireCount(c,
                "SELECT count(*) FROM synthetic_table", 0));
    }
}
