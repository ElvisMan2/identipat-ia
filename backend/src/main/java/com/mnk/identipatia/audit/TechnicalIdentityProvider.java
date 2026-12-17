package com.mnk.identipatia.audit;

import java.util.function.Supplier;

/** A deployment must provide its actual process hostname; no DNS or fallback identity is used. */
public final class TechnicalIdentityProvider {
    private final Supplier<String> hostnameSource;

    public TechnicalIdentityProvider(Supplier<String> hostnameSource) {
        if (hostnameSource == null) {
            throw new AuditContextException("Audit hostname source is required");
        }
        this.hostnameSource = hostnameSource;
    }

    public static TechnicalIdentityProvider fromEnvironment() {
        return new TechnicalIdentityProvider(() -> {
            String linux = System.getenv("HOSTNAME");
            return linux == null || linux.isBlank() ? System.getenv("COMPUTERNAME") : linux;
        });
    }

    public String hostname() {
        String host = hostnameSource.get();
        validateHostname(host);
        return host;
    }

    static void validateHostname(String host) {
        AuditContext.validate(host, 80, "hostname");
        if (!host.matches("[A-Za-z0-9](?:[A-Za-z0-9-]*[A-Za-z0-9])?(?:\\.[A-Za-z0-9](?:[A-Za-z0-9-]*[A-Za-z0-9])?)*")) {
            throw new AuditContextException("Audit hostname is invalid");
        }
    }
}
