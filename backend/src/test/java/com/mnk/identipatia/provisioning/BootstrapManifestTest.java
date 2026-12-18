package com.mnk.identipatia.provisioning;

import com.mnk.identipatia.analysis.result.v2.ProtectionType;
import com.mnk.identipatia.audit.AuditContext;
import com.mnk.identipatia.audit.AuditContextException;
import com.mnk.identipatia.audit.AuditValuesFactory;
import com.mnk.identipatia.audit.TechnicalActor;
import com.mnk.identipatia.audit.TechnicalIdentityProvider;
import com.mnk.identipatia.guidance.service.ProtectionGuideContentHasher;
import com.mnk.identipatia.legal.service.LegalDocumentContentHasher;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.Arrays;

import static org.junit.jupiter.api.Assertions.*;

class BootstrapManifestTest {
    private static final Instant WHEN = Instant.parse("2026-12-18T10:00:00Z");
    static BootstrapManifest synthetic() {
        var hasher = new ProtectionGuideContentHasher();
        var guides = Arrays.stream(ProtectionType.values()).map(type -> new BootstrapManifest.Guide(
                java.util.UUID.nameUUIDFromBytes(type.name().getBytes(java.nio.charset.StandardCharsets.UTF_8)),
                type, 1, "ACTIVE",
                "Synthetic description", "<p>Synthetic instructions</p>",
                hasher.sha256(type, "Synthetic description", "<p>Synthetic instructions</p>"), WHEN, WHEN))
                .toList();
        return new BootstrapManifest(ProvisioningTargetTest.target().operationId(), "E_ISOLATED",
                "approval:fixture-1234", "test-only", "fixture-v1", true, guides,
                new BootstrapManifest.Disclaimer(java.util.UUID.fromString("238d86d4-2b6d-4db3-ac9e-2316d0c164d1"),
                        3, "Synthetic disclaimer", "Synthetic content",
                        BootstrapManifest.sha("Synthetic content".getBytes(java.nio.charset.StandardCharsets.UTF_8)), WHEN),
                new BootstrapManifest.Legal(java.util.UUID.fromString("b382ec3a-3ef0-40e5-ab3a-ce790f471450"),
                        "Synthetic legal", "<p>Synthetic legal text</p>",
                        new LegalDocumentContentHasher().sha256("Synthetic legal", "<p>Synthetic legal text</p>"),
                        WHEN, WHEN),
                new BootstrapManifest.Admin("Ada", "Example", "Testing", "DNI", "00000001",
                        LocalDate.of(1990, 1, 1), "X", "synthetic@example.invalid", "000000000",
                        "Tester"));
    }

    @Test void requiresExternalDigestAndSevenDomainTypes() {
        byte[] bytes = "synthetic fixture".getBytes(java.nio.charset.StandardCharsets.UTF_8);
        var manifest = synthetic();
        assertDoesNotThrow(() -> manifest.validate(ProvisioningTargetTest.target(), bytes,
                BootstrapManifest.sha(bytes)));
        assertThrows(IllegalArgumentException.class,
                () -> manifest.validate(ProvisioningTargetTest.target(), bytes, "unapproved"));
        var incomplete = new BootstrapManifest(manifest.operationId(), manifest.environment(),
                manifest.approvalReference(), manifest.sourceReference(), manifest.sourceVersion(), true,
                manifest.guides().subList(0, 6), manifest.disclaimer(), manifest.legal(), manifest.admin());
        assertThrows(IllegalArgumentException.class,
                () -> incomplete.validate(ProvisioningTargetTest.target(), bytes, BootstrapManifest.sha(bytes)));
        var productionFixture = new BootstrapManifest(manifest.operationId(), "F_INSTITUTIONAL",
                manifest.approvalReference(), manifest.sourceReference(), manifest.sourceVersion(), true,
                manifest.guides(), manifest.disclaimer(), manifest.legal(), manifest.admin());
        var productionTarget = new ProvisioningTarget("F_INSTITUTIONAL", "db.example.org", 5432,
                "identipat_e_new", "postgres", "platform_control", "identipat_migrator",
                "identipat_runtime", manifest.operationId(), manifest.approvalReference(), "192.0.2.10");
        assertThrows(IllegalArgumentException.class,
                () -> productionFixture.validate(productionTarget, bytes, BootstrapManifest.sha(bytes)));
    }

    @Test void legalBootstrapActorCanOnlyInsert() {
        var hostname = new TechnicalIdentityProvider(() -> "synthetic-host");
        var actor = AuditContext.bootstrap(TechnicalActor.LEGAL_BOOTSTRAP, hostname);
        assertEquals("BST:LEGAL_BOOTSTRAP", actor.actor());
        var values = new AuditValuesFactory(Clock.fixed(WHEN, ZoneOffset.UTC));
        assertEquals(WHEN, values.insertion(actor).at());
        assertThrows(AuditContextException.class, () -> values.update(actor));
        assertThrows(AuditContextException.class,
                () -> AuditContext.process(TechnicalActor.LEGAL_BOOTSTRAP, hostname));
    }
}
