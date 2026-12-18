package com.mnk.identipatia.provisioning;

import com.mnk.identipatia.analysis.result.v2.ProtectionType;
import com.mnk.identipatia.guidance.service.ProtectionGuideContentHasher;
import com.mnk.identipatia.guidance.service.ProtectionGuideSanitizer;
import com.mnk.identipatia.legal.html.LegalDocumentHtmlSanitizer;
import com.mnk.identipatia.legal.service.LegalDocumentContentHasher;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.time.LocalDate;
import java.util.HashSet;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/** Approval digest is supplied separately, by the authorizing platform. */
public record BootstrapManifest(UUID operationId, String environment, String approvalReference,
        String sourceReference, String sourceVersion, boolean fixture, List<Guide> guides, Disclaimer disclaimer,
        Legal legal, Admin admin) {
    public record Guide(UUID id, ProtectionType type, long version, String status, String description, String html,
            String sha256, Instant lastVerifiedAt, Instant activatedAt) {}
    public record Disclaimer(UUID id, long version, String title, String content, String sha256,
            Instant activatedAt) {}
    public record Legal(UUID id, String title, String html, String sha256, Instant effectiveAt,
            Instant capturedAt) {}
    public record Admin(String firstName, String paternalLastName, String maternalLastName,
            String documentType, String document, LocalDate birthDate, String gender,
            String email, String phone, String profession) {}

    public void validate(ProvisioningTarget target, byte[] rawBytes, String approvedSha256) {
        if (!target.operationId().equals(operationId) || !target.environment().equals(environment)
                || !target.approvalReference().equals(approvalReference)
                || sourceReference == null || sourceReference.isBlank() || sourceVersion == null
                || sourceVersion.isBlank() || (fixture && !"E_ISOLATED".equals(environment))
                || !sha(rawBytes).equals(approvedSha256))
            throw new IllegalArgumentException("Manifest approval or provenance mismatch");
        if (guides == null || guides.size() < ProtectionType.values().length || disclaimer == null
                || legal == null || admin == null) throw new IllegalArgumentException("Incomplete bootstrap plan");
        ProtectionGuideSanitizer guideSanitizer = new ProtectionGuideSanitizer();
        ProtectionGuideContentHasher guideHasher = new ProtectionGuideContentHasher();
        Set<String> versions = new HashSet<>();
        Set<UUID> ids = new HashSet<>();
        Map<ProtectionType, Integer> activeTypes = new HashMap<>();
        for (Guide guide : guides) {
            if (guide == null || !validId(guide.id()) || !ids.add(guide.id())
                    || guide.type() == null || guide.version() < 1
                    || guide.version() == Long.MAX_VALUE
                    || !versions.add(guide.type() + ":" + guide.version())
                    || (!"ACTIVE".equals(guide.status()) && !"DRAFT".equals(guide.status()))
                    || guide.description() == null || guide.description().isBlank()
                    || !guide.description().equals(guide.description().trim())
                    || guide.description().length() > 240 || guide.html() == null
                    || guide.html().length() > 50000
                    || ("ACTIVE".equals(guide.status()) && (guide.lastVerifiedAt() == null
                        || guide.activatedAt() == null || guide.lastVerifiedAt().isBefore(guide.activatedAt())))
                    || ("DRAFT".equals(guide.status()) && (guide.lastVerifiedAt() != null
                        || guide.activatedAt() != null))
                    || !guide.html().equals(guideSanitizer.sanitize(guide.html()))
                    || !guideSanitizer.hasVisibleText(guide.html())
                    || !guideHasher.sha256(guide.type(), guide.description(), guide.html()).equals(guide.sha256()))
                throw new IllegalArgumentException("Invalid approved guide");
            if ("ACTIVE".equals(guide.status())) activeTypes.merge(guide.type(), 1, Integer::sum);
        }
        if (activeTypes.size() != ProtectionType.values().length
                || activeTypes.values().stream().anyMatch(count -> count != 1))
            throw new IllegalArgumentException("One active guide per protection type required");
        if (!validId(disclaimer.id()) || disclaimer.version() < 1 || disclaimer.title() == null
                || disclaimer.title().isBlank()
                || !disclaimer.title().equals(disclaimer.title().trim())
                || disclaimer.title().length() > 120 || disclaimer.content() == null
                || disclaimer.content().isBlank() || !disclaimer.content().equals(disclaimer.content().trim())
                || disclaimer.content().length() > 20000
                || disclaimer.activatedAt() == null || !sha(disclaimer.content().getBytes(StandardCharsets.UTF_8))
                .equals(disclaimer.sha256())) throw new IllegalArgumentException("Invalid approved disclaimer");
        LegalDocumentHtmlSanitizer legalSanitizer = new LegalDocumentHtmlSanitizer();
        if (!validId(legal.id()) || legal.title() == null || legal.title().isBlank()
                || legal.title().length() > 255
                || !legal.title().equals(legal.title().trim())
                || legal.html() == null || !legal.html().equals(legalSanitizer.sanitize(legal.html()))
                || !legalSanitizer.hasVisibleText(legal.html()) || legal.effectiveAt() == null
                || legal.capturedAt() == null || legal.capturedAt().isAfter(legal.effectiveAt())
                || !new LegalDocumentContentHasher().sha256(legal.title(), legal.html()).equals(legal.sha256()))
            throw new IllegalArgumentException("Invalid approved legal document");
        if (blank(admin.firstName()) || blank(admin.paternalLastName()) || blank(admin.maternalLastName())
                || blank(admin.documentType()) || blank(admin.document()) || admin.birthDate() == null
                || blank(admin.gender()) || blank(admin.email()) || blank(admin.phone())
                || blank(admin.profession()) || !admin.email().matches("[^@\\s]+@[^@\\s]+\\.[^@\\s]+")
                || !bounded(admin.firstName()) || !bounded(admin.paternalLastName())
                || !bounded(admin.maternalLastName()) || !bounded(admin.documentType())
                || !bounded(admin.document()) || !bounded(admin.gender()) || !bounded(admin.email())
                || !bounded(admin.phone()) || !bounded(admin.profession()))
            throw new IllegalArgumentException("Incomplete initial ADMIN");
    }

    private static boolean blank(String value) { return value == null || value.isBlank(); }
    private static boolean validId(UUID id) { return id != null && !id.equals(new UUID(0, 0)); }
    private static boolean bounded(String value) { return value.length() <= 255 && value.equals(value.trim()); }
    public static String sha(byte[] bytes) {
        try { return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes)); }
        catch (NoSuchAlgorithmException e) { throw new IllegalStateException(e); }
    }
}
