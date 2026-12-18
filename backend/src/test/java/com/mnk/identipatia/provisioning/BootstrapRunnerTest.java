package com.mnk.identipatia.provisioning;

import com.mnk.identipatia.audit.TechnicalIdentityProvider;
import org.junit.jupiter.api.Test;

import javax.sql.DataSource;
import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.Statement;
import java.sql.SQLException;
import java.time.Clock;
import java.time.LocalDate;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class BootstrapRunnerTest {
    private static ProvisioningRunner.Receipt receipt() {
        var t = ProvisioningTargetTest.target();
        return new ProvisioningRunner.Receipt(t.operationId(), t.environment(), t.database(), 314,
                t.expectedServerAddress(), t.port(), java.time.Instant.parse("2026-12-18T10:00:00Z"));
    }

    @Test void unapprovedManifestAndWrongReceiptNeverConnect() throws Exception {
        DataSource migrator = mock(DataSource.class);
        var runner = new BootstrapRunner(ProvisioningTargetTest.target(), migrator,
                new TechnicalIdentityProvider(() -> "synthetic-host"), Clock.systemUTC());
        byte[] bytes = "synthetic".getBytes(StandardCharsets.UTF_8);
        assertThrows(IllegalArgumentException.class, () -> runner.apply(receipt(),
                BootstrapManifestTest.synthetic(), bytes, "unapproved", "synthetic-secret".toCharArray()));
        var wrong = new ProvisioningRunner.Receipt(receipt().operationId(), receipt().environment(),
                receipt().database(), 315, "203.0.113.2", receipt().port(), receipt().startedAt());
        assertThrows(IllegalArgumentException.class, () -> runner.verify(wrong,
                BootstrapManifestTest.synthetic(), bytes, BootstrapManifest.sha(bytes),
                "synthetic-secret".toCharArray()));
        verifyNoInteractions(migrator);
    }

    @Test void rerunMatchesAdminCredentialWithoutUpdatingOrReencodingIt() throws Exception {
        var runner = new BootstrapRunner(ProvisioningTargetTest.target(), mock(DataSource.class),
                new TechnicalIdentityProvider(() -> "synthetic-host"), Clock.systemUTC());
        var admin = BootstrapManifestTest.synthetic().admin();
        Connection c = mock(Connection.class);
        PreparedStatement p = mock(PreparedStatement.class);
        ResultSet rs = mock(ResultSet.class);
        when(c.prepareStatement(startsWith("SELECT \"VC_CLAVE\""))).thenReturn(p);
        when(p.executeQuery()).thenReturn(rs);
        when(rs.next()).thenReturn(true, false);
        when(rs.getString(1)).thenReturn(new BCryptPasswordEncoder().encode("synthetic-secret"));
        when(rs.getString(2)).thenReturn(admin.firstName());
        when(rs.getString(3)).thenReturn(admin.paternalLastName());
        when(rs.getString(4)).thenReturn(admin.maternalLastName());
        when(rs.getString(5)).thenReturn(admin.documentType());
        when(rs.getObject(6, LocalDate.class)).thenReturn(admin.birthDate());
        when(rs.getString(7)).thenReturn(admin.gender());
        when(rs.getString(8)).thenReturn(admin.email());
        when(rs.getString(9)).thenReturn(admin.phone());
        when(rs.getString(10)).thenReturn(admin.profession());
        runner.verifyInitialAdmin(c, admin, "synthetic-secret");
        verify(p).setString(1, admin.document());
        verify(c, times(1)).prepareStatement(anyString());
        verify(p, never()).executeUpdate();
    }

    @Test void rerunRejectsDivergentAdminCredentialWithoutWriting() throws Exception {
        var runner = new BootstrapRunner(ProvisioningTargetTest.target(), mock(DataSource.class),
                new TechnicalIdentityProvider(() -> "synthetic-host"), Clock.systemUTC());
        Connection c = mock(Connection.class);
        PreparedStatement p = mock(PreparedStatement.class);
        ResultSet rs = mock(ResultSet.class);
        when(c.prepareStatement(anyString())).thenReturn(p);
        when(p.executeQuery()).thenReturn(rs);
        when(rs.next()).thenReturn(true);
        when(rs.getString(1)).thenReturn(new BCryptPasswordEncoder().encode("another-secret"));
        assertThrows(SQLException.class, () -> runner.verifyInitialAdmin(c,
                BootstrapManifestTest.synthetic().admin(), "synthetic-secret"));
        verify(p, never()).executeUpdate();
    }

    @Test void bootstrapRejectsOpenedOrBusyDatabaseBeforeAnyWrite() throws Exception {
        Connection c = mock(Connection.class);
        PreparedStatement privilege = mock(PreparedStatement.class);
        ResultSet rights = mock(ResultSet.class);
        when(c.prepareStatement(anyString())).thenReturn(privilege);
        when(privilege.executeQuery()).thenReturn(rights);
        when(rights.next()).thenReturn(true);
        when(rights.getBoolean(1)).thenReturn(true, false);
        assertThrows(SQLException.class, () -> BootstrapRunner.requireClosedTarget(c, "runtime"));
        verify(c, never()).createStatement();
        Statement sessions = mock(Statement.class);
        ResultSet rows = mock(ResultSet.class);
        when(c.createStatement()).thenReturn(sessions);
        when(sessions.executeQuery(anyString())).thenReturn(rows);
        when(rows.next()).thenReturn(true);
        when(rows.getLong(1)).thenReturn(1L);
        assertThrows(SQLException.class, () -> BootstrapRunner.requireClosedTarget(c, "runtime"));
        verify(privilege, never()).executeUpdate();
        verify(sessions, never()).executeUpdate(anyString());
    }
}
