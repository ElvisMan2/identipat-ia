package com.mnk.identipatia.audit;

import java.util.List;

/** Builds request audit contexts after the caller has verified the human identity. */
public final class HttpAuditContextFactory {
    private final ClientIpResolver clientIpResolver;

    public HttpAuditContextFactory(ClientIpResolver clientIpResolver) {
        if (clientIpResolver == null) {
            throw new AuditContextException("Audit client IP resolver is required");
        }
        this.clientIpResolver = clientIpResolver;
    }

    /** Resolves the HTTP source before a session has established its user identity. */
    public String clientIp(String transportPeer, List<String> forwardedForHeaders) {
        return clientIpResolver.resolve(transportPeer, forwardedForHeaders);
    }

    /** The ID must come from the verified ADMIN principal, never request content. */
    public AuditContext admin(long verifiedAdminId, String transportPeer, List<String> forwardedForHeaders) {
        return AuditContext.admin(verifiedAdminId, clientIp(transportPeer, forwardedForHeaders));
    }

    /** The ID must come from a verified STANDARD session or identity. */
    public AuditContext standard(long verifiedStandardId, String transportPeer, List<String> forwardedForHeaders) {
        return AuditContext.standard(verifiedStandardId, clientIp(transportPeer, forwardedForHeaders));
    }

    /** Only for the initial STANDARD user insert; no caller-supplied actor or ID. */
    public AuditContext registration(String transportPeer, List<String> forwardedForHeaders) {
        return AuditContext.registration(clientIp(transportPeer, forwardedForHeaders));
    }

    /** Only for an affirmative terms acceptance during the same initial registration. */
    public AuditContext registrationTerms(String transportPeer, List<String> forwardedForHeaders) {
        return AuditContext.registrationTerms(clientIp(transportPeer, forwardedForHeaders));
    }

    /** Only for the initial preauthentication session INSERT. */
    public AuditContext sessionCreation(String transportPeer, List<String> forwardedForHeaders) {
        return AuditContext.preauthenticationSessionCreate(clientIp(transportPeer, forwardedForHeaders));
    }
}
