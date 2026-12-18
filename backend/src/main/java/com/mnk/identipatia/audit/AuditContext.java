package com.mnk.identipatia.audit;

import java.nio.charset.StandardCharsets;

/** Validated, immutable identity and origin for one logical write. */
public record AuditContext(AuditOrigin origin, String actor, String host) {
    public AuditContext {
        if (origin == null) {
            throw new AuditContextException("Audit origin is required");
        }
        validate(actor, 35, "actor");
        validate(host, 80, "host");
        String prefix = switch (origin) {
            case ADMIN -> "ADM:";
            case STANDARD -> "STD:";
            case REGISTRATION -> "REG:";
            case PREAUTHENTICATION -> "PRE:";
            case PROCESS -> "PRC:";
            case BOOTSTRAP -> "BST:";
        };
        if (!actor.startsWith(prefix)) {
            throw new AuditContextException("Audit actor does not match origin");
        }
        String suffix = actor.substring(prefix.length());
        if (origin == AuditOrigin.ADMIN || origin == AuditOrigin.STANDARD
                || origin == AuditOrigin.REGISTRATION || origin == AuditOrigin.PREAUTHENTICATION) {
            if (origin == AuditOrigin.REGISTRATION) {
                if (!"STANDARD".equals(suffix) && !"TERMS".equals(suffix)) {
                    throw new AuditContextException("Audit registration actor is invalid");
                }
            } else if (origin == AuditOrigin.PREAUTHENTICATION) {
                if (!"SESSION_CREATE".equals(suffix)) {
                    throw new AuditContextException("Audit preauthentication actor is invalid");
                }
            } else {
                if (!suffix.matches("[1-9][0-9]*")) {
                    throw new AuditContextException("Audit user ID is invalid");
                }
                try {
                    if (Long.parseLong(suffix) <= 0) {
                        throw new NumberFormatException();
                    }
                } catch (NumberFormatException ex) {
                    throw new AuditContextException("Audit user ID is invalid");
                }
            }
            if (!host.equals(ClientIpResolver.canonicalIp(host))) {
                throw new AuditContextException("Audit client IP is invalid");
            }
        } else {
            try {
                TechnicalActor.valueOf(suffix);
            } catch (IllegalArgumentException ex) {
                throw new AuditContextException("Audit technical actor is invalid");
            }
            boolean bootstrapActor = suffix.equals(TechnicalActor.MIGRATION.name())
                    || suffix.equals(TechnicalActor.REPORT_BOOTSTRAP.name())
                    || suffix.equals(TechnicalActor.GUIDE_BOOTSTRAP.name())
                    || suffix.equals(TechnicalActor.LEGAL_BOOTSTRAP.name())
                    || suffix.equals(TechnicalActor.ADMIN_PROVISIONING.name());
            if ((origin == AuditOrigin.BOOTSTRAP) != bootstrapActor) {
                throw new AuditContextException("Audit technical actor does not match origin");
            }
            TechnicalIdentityProvider.validateHostname(host);
        }
    }

    public static AuditContext admin(long verifiedUserId, String verifiedClientIp) {
        return human(AuditOrigin.ADMIN, verifiedUserId, verifiedClientIp);
    }

    public static AuditContext standard(long resolvedUserId, String verifiedClientIp) {
        return human(AuditOrigin.STANDARD, resolvedUserId, verifiedClientIp);
    }

    /** Only for the initial STANDARD user insert, before a generated ID exists. */
    public static AuditContext registration(String verifiedClientIp) {
        return new AuditContext(AuditOrigin.REGISTRATION, "REG:STANDARD",
                ClientIpResolver.canonicalIp(verifiedClientIp));
    }

    /** Only for the terms acceptance INSERT tied to an initial registration. */
    public static AuditContext registrationTerms(String verifiedClientIp) {
        return new AuditContext(AuditOrigin.REGISTRATION, "REG:TERMS",
                ClientIpResolver.canonicalIp(verifiedClientIp));
    }

    /** Only for a session INSERT before the requester has a verified identity. */
    public static AuditContext preauthenticationSessionCreate(String verifiedClientIp) {
        return new AuditContext(AuditOrigin.PREAUTHENTICATION, "PRE:SESSION_CREATE",
                ClientIpResolver.canonicalIp(verifiedClientIp));
    }

    private static AuditContext human(AuditOrigin origin, long id, String ip) {
        if (id <= 0) {
            throw new AuditContextException("Audit user ID is invalid");
        }
        String canonicalIp = ClientIpResolver.canonicalIp(ip);
        return new AuditContext(origin, (origin == AuditOrigin.ADMIN ? "ADM:" : "STD:") + id, canonicalIp);
    }

    public static AuditContext process(TechnicalActor actor, TechnicalIdentityProvider provider) {
        return technical(AuditOrigin.PROCESS, actor, provider);
    }

    public static AuditContext bootstrap(TechnicalActor actor, TechnicalIdentityProvider provider) {
        return technical(AuditOrigin.BOOTSTRAP, actor, provider);
    }

    private static AuditContext technical(AuditOrigin origin, TechnicalActor actor,
            TechnicalIdentityProvider provider) {
        if (actor == null || provider == null) {
            throw new AuditContextException("Audit technical identity is required");
        }
        if (origin == AuditOrigin.PROCESS && (actor == TechnicalActor.MIGRATION
                || actor == TechnicalActor.REPORT_BOOTSTRAP || actor == TechnicalActor.GUIDE_BOOTSTRAP
                || actor == TechnicalActor.LEGAL_BOOTSTRAP
                || actor == TechnicalActor.ADMIN_PROVISIONING)) {
            throw new AuditContextException("Audit technical actor does not match origin");
        }
        if (origin == AuditOrigin.BOOTSTRAP && actor != TechnicalActor.MIGRATION
                && actor != TechnicalActor.REPORT_BOOTSTRAP && actor != TechnicalActor.GUIDE_BOOTSTRAP
                && actor != TechnicalActor.LEGAL_BOOTSTRAP
                && actor != TechnicalActor.ADMIN_PROVISIONING) {
            throw new AuditContextException("Audit technical actor does not match origin");
        }
        return new AuditContext(origin, (origin == AuditOrigin.PROCESS ? "PRC:" : "BST:") + actor.name(),
                provider.hostname());
    }

    static void validate(String value, int maxBytes, String field) {
        if (value == null || value.isBlank() || !value.equals(value.strip())
                || value.getBytes(StandardCharsets.UTF_8).length > maxBytes
                || value.codePoints().anyMatch(Character::isISOControl)) {
            throw new AuditContextException("Audit " + field + " is invalid");
        }
    }
}
