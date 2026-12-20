package com.mnk.identipatia.provisioning;

import org.junit.jupiter.api.Test;

import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

class ProvisioningTargetTest {
    private static final UUID OP = UUID.fromString("cc012d27-af8d-493b-9d65-8392ba3daf03");
    static ProvisioningTarget target() {
        return new ProvisioningTarget("E_ISOLATED", "db.example.org", 5432, "identipat_e_new",
                "postgres", "platform_control", "identipat_migrator", "identipat_runtime", OP,
                "approval:fixture-1234", "192.0.2.10");
    }

    @Test void rejectsExistingAndUnsafeTargetShapes() {
        assertThrows(IllegalArgumentException.class, () -> new ProvisioningTarget("E_ISOLATED",
                "db.example.org", 5432, "postgres", "postgres", "control", "migrator", "runtime", OP,
                "approval:fixture-1234", "192.0.2.10"));
        assertThrows(IllegalArgumentException.class, () -> ProvisioningTarget.identifier("x\";DROP DATABASE y"));
        assertThrows(IllegalArgumentException.class, () -> new ProvisioningTarget("E_ISOLATED",
                "db.example.org", 5432, "identipat_e_new", "postgres", "control", "migrator", "runtime",
                new UUID(0, 0), "approval:fixture-1234", "192.0.2.10"));
        assertThrows(IllegalArgumentException.class, () -> new ProvisioningTarget("F_INSTITUTIONAL",
                "db.example.org", 5432, "identipat_e_new", "postgres", "control", "migrator", "migrator",
                OP, "approval:fixture-1234", "192.0.2.10"));
    }

    @Test void bindsObservedDatabaseIdentity() {
        DbIdentity id = new DbIdentity("identipat_e_new", 314L, "192.0.2.10", 5432,
                "identipat_migrator", 160000, false, java.time.Instant.parse("2026-12-18T10:00:00Z"), true);
        assertDoesNotThrow(() -> id.require(target(), "identipat_migrator", 314));
        assertThrows(IllegalStateException.class, () -> id.require(target(), "identipat_runtime", 314));
        assertThrows(IllegalStateException.class, () -> id.require(target(), "identipat_migrator", 315));
        assertThrows(IllegalStateException.class, () -> new DbIdentity(id.database(), id.oid(),
                id.address(), id.port(), id.user(), 160000, true, id.databaseTime(), true)
                .require(target(), id.user(), id.oid()));
    }

    @Test void acceptsPostgresHostPrefixesAndPreservesExactIdentityComparison() {
        var ipv4 = new ProvisioningTarget("E_ISOLATED", "localhost", 55432, "identipat_e_new",
                "postgres", "control", "migrator", "runtime", OP, "approval:fixture-1234",
                "172.17.0.3/32");
        var ipv6 = new ProvisioningTarget("F_INSTITUTIONAL", "db.example.org", 5432, "identipat_e_new",
                "postgres", "control", "migrator", "runtime", OP, "approval:fixture-1234",
                "2001:db8::3/128");
        assertEquals("172.17.0.3/32", ipv4.expectedServerAddress());
        assertEquals("2001:db8::3/128", ipv6.expectedServerAddress());
        var exact = new DbIdentity("identipat_e_new", 314L, "172.17.0.3/32", 55432,
                "migrator", 160000, false, java.time.Instant.parse("2026-12-18T10:00:00Z"), true);
        assertDoesNotThrow(() -> exact.require(ipv4, "migrator", 314));
        assertThrows(IllegalStateException.class, () -> new DbIdentity("identipat_e_new", 314L,
                "172.17.0.3", 55432, "migrator", 160000, false, exact.databaseTime(), true)
                .require(ipv4, "migrator", 314));
    }

    @Test void rejectsInvalidIpLiteralsDnsAndNonHostMasks() {
        for (String address : java.util.List.of("db.example.org", "256.1.2.3", "192.0.2.1/24",
                "192.0.2.1/128", "192.0.2.01", "2001:db8::1/64", "2001:db8::1/32",
                "2001:db8::gg/128", "2001:db8::1%eth0", "1.2.3/32", "1.2.3.4/32/32")) {
            assertThrows(IllegalArgumentException.class, () -> new ProvisioningTarget("E_ISOLATED",
                    "localhost", 55432, "identipat_e_new", "postgres", "control", "migrator",
                    "runtime", OP, "approval:fixture-1234", address), address);
        }
    }

    @Test void rejectsWrongServerVersionAddressPortAndIndirectRole() {
        var id = new DbIdentity("identipat_e_new", 314L, "192.0.2.10", 5432,
                "identipat_migrator", 160000, false, java.time.Instant.parse("2026-12-18T10:00:00Z"), true);
        for (var bad : java.util.List.of(
                new DbIdentity(id.database(), id.oid(), id.address(), id.port(), id.user(), 150000,
                        false, id.databaseTime(), true),
                new DbIdentity(id.database(), id.oid(), "192.0.2.11", id.port(), id.user(), 160000,
                        false, id.databaseTime(), true),
                new DbIdentity(id.database(), id.oid(), id.address(), 5433, id.user(), 160000,
                        false, id.databaseTime(), true),
                new DbIdentity(id.database(), id.oid(), id.address(), id.port(), id.user(), 160000,
                        false, id.databaseTime(), false))) {
            assertThrows(IllegalStateException.class,
                    () -> bad.require(target(), "identipat_migrator", 314));
        }
    }
}
