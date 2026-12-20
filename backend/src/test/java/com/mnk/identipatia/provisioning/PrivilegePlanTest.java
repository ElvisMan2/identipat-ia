package com.mnk.identipatia.provisioning;

import org.junit.jupiter.api.Test;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.startsWith;
import static org.mockito.Mockito.*;

class PrivilegePlanTest {
    @Test void rightsCheckBindsExactSchemaAndKeepsQualifiedRelationNames() throws SQLException {
        var target = ProvisioningTargetTest.target();
        var plan = new PrivilegePlan(target, null);
        Connection connection = mock(Connection.class);
        PreparedStatement database = mock(PreparedStatement.class);
        PreparedStatement table = mock(PreparedStatement.class);
        PreparedStatement schema = mock(PreparedStatement.class);
        PreparedStatement sequence = mock(PreparedStatement.class);
        when(connection.prepareStatement(startsWith("SELECT has_database_privilege(?, current_database()")))
                .thenReturn(database);
        when(connection.prepareStatement("SELECT has_table_privilege(?, ?, ?)")).thenReturn(table);
        when(connection.prepareStatement(startsWith("SELECT has_schema_privilege("))).thenAnswer(call -> {
            String sql = call.getArgument(0);
            assertTrue(sql.contains("has_schema_privilege(?, ?::text, 'USAGE')"));
            assertTrue(sql.contains("has_schema_privilege(?, ?::text, 'CREATE')"));
            assertTrue(sql.contains("'public.flyway_schema_history', 'SELECT'"));
            return schema;
        });
        when(connection.prepareStatement(startsWith("SELECT has_sequence_privilege("))).thenReturn(sequence);
        when(database.executeQuery()).thenReturn(mock(ResultSet.class));
        when(table.executeQuery()).thenAnswer(call -> {
            var calls = mockingDetails(table).getInvocations().stream()
                    .filter(invocation -> invocation.getMethod().getName().equals("setString")).toList();
            String relation = calls.get(calls.size() - 2).getArgument(1);
            String privilege = calls.getLast().getArgument(1);
            var physical = PrivilegePlan.TABLE_RIGHTS.entrySet().stream()
                    .filter(entry -> relation.equals("\"USR_IDENTIPAT_IA\".\"" + entry.getKey() + "\""))
                    .findFirst().orElseThrow();
            ResultSet row = mock(ResultSet.class);
            when(row.getBoolean(1)).thenReturn(physical.getValue().contains(PrivilegePlan.Right.valueOf(privilege)));
            return row;
        });
        ResultSet schemaRights = mock(ResultSet.class);
        when(schema.executeQuery()).thenReturn(schemaRights);
        when(schemaRights.getBoolean(1)).thenReturn(true);
        when(schemaRights.getBoolean(2)).thenReturn(true);
        when(schemaRights.getBoolean(5)).thenReturn(true);
        ResultSet sequenceRights = mock(ResultSet.class);
        when(sequence.executeQuery()).thenReturn(sequenceRights);
        when(sequenceRights.getBoolean(1)).thenReturn(true);

        plan.requireRights(connection, false);
        verify(schema).setString(3, "USR_IDENTIPAT_IA");
        verify(schema).setString(6, "USR_IDENTIPAT_IA");
        for (String name : SchemaContract.SEQUENCES) {
            String qualified = "\"USR_IDENTIPAT_IA\".\"" + name + "\"";
            verify(sequence).setString(2, qualified);
            verify(sequence).setString(4, qualified);
        }
        when(schemaRights.getBoolean(4)).thenReturn(true);
        assertThrows(SQLException.class, () -> plan.requireRights(connection, false));
        when(schemaRights.getBoolean(4)).thenReturn(false);
        when(schemaRights.getBoolean(2)).thenReturn(false);
        assertThrows(SQLException.class, () -> plan.requireRights(connection, false));
    }

    @Test void explicitRightsCoverNineteenTablesWithoutBroadGrants() {
        assertEquals(SchemaContract.TABLES, PrivilegePlan.TABLE_RIGHTS.keySet());
        assertTrue(PrivilegePlan.TABLE_RIGHTS.get("TE_IDEMPOTENCIA_ANALISIS")
                .contains(PrivilegePlan.Right.DELETE));
        assertFalse(PrivilegePlan.TABLE_RIGHTS.get("TH_DOCUMENTO_LEGAL")
                .contains(PrivilegePlan.Right.UPDATE));
        var plan = new PrivilegePlan(ProvisioningTargetTest.target(), null);
        String sql = String.join("\n", plan.preparationSql());
        assertFalse(sql.contains("GRANT ALL"));
        assertFalse(sql.contains("GRANT CONNECT"));
        assertFalse(sql.contains("GRANT UPDATE ON SEQUENCE"));
        assertTrue(sql.contains("public.flyway_schema_history"));
        assertThrows(IllegalArgumentException.class, () -> new PrivilegePlan.OpenAuthorization(
                ProvisioningTargetTest.target().operationId(), "E_ISOLATED", "other", 314,
                "192.0.2.10", 5432, "identipat_runtime", "approved-manifest-sha", "open:fixture-1234")
                .require(ProvisioningTargetTest.target(),
                new ProvisioningRunner.Receipt(ProvisioningTargetTest.target().operationId(),
                        "E_ISOLATED", "identipat_e_new", 314, "192.0.2.10", 5432,
                        java.time.Instant.parse("2026-12-18T10:00:00Z")), "approved-manifest-sha"));
    }

    @Test void wrongOpeningAuthorizationNeverConnectsOrGrants() {
        javax.sql.DataSource source = org.mockito.Mockito.mock(javax.sql.DataSource.class);
        var target = ProvisioningTargetTest.target();
        var receipt = new ProvisioningRunner.Receipt(target.operationId(), target.environment(),
                target.database(), 314, target.expectedServerAddress(), target.port(),
                java.time.Instant.parse("2026-12-18T10:00:00Z"));
        var wrong = new PrivilegePlan.OpenAuthorization(target.operationId(), target.environment(),
                target.database(), 314, target.expectedServerAddress(), target.port(),
                target.runtimeRole(), "wrong", "open:fixture-1234");
        assertThrows(IllegalArgumentException.class, () -> new PrivilegePlan(target, source).open(
                receipt, wrong, BootstrapManifestTest.synthetic(), new byte[0], "approved",
                "synthetic-secret".toCharArray()));
        org.mockito.Mockito.verifyNoInteractions(source);
    }
}
