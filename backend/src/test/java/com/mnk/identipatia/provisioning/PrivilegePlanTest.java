package com.mnk.identipatia.provisioning;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class PrivilegePlanTest {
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
