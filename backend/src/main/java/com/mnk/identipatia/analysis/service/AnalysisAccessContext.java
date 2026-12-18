package com.mnk.identipatia.analysis.service;

import com.mnk.identipatia.model.StandardSession;
import com.mnk.identipatia.model.User;
import com.mnk.identipatia.audit.AuditContext;
import com.mnk.identipatia.audit.AuditContextException;
import com.mnk.identipatia.audit.AuditOrigin;

import java.util.Objects;

/**
 * Identifies the mutually exclusive context that owns an analysis. A STANDARD
 * context has a session and later requires its consent event; an ADMIN context
 * is derived from JWT and persists both access-context columns as null.
 */
public record AnalysisAccessContext(Mode mode, User user, StandardSession session, AuditContext auditContext) {

    public AnalysisAccessContext {
        Objects.requireNonNull(mode, "mode");
        Objects.requireNonNull(user, "user");
        if ((mode == Mode.STANDARD_SESSION) != (session != null)) {
            throw new IllegalArgumentException("Only STANDARD access has a session");
        }
        if (auditContext != null) {
            AuditOrigin expected = mode == Mode.ADMIN_JWT ? AuditOrigin.ADMIN : AuditOrigin.STANDARD;
            if (auditContext.origin() != expected
                    || !auditContext.actor().equals((expected == AuditOrigin.ADMIN ? "ADM:" : "STD:")
                            + user.getUserId())) {
                throw new AuditContextException("Analysis audit actor does not match verified access");
            }
        }
    }

    public AnalysisAccessContext(Mode mode, User user, StandardSession session) {
        this(mode, user, session, null);
    }

    public AuditContext requireAuditContext() {
        if (auditContext == null) {
            throw new AuditContextException("Verified analysis audit context is required");
        }
        return auditContext;
    }

    public static AnalysisAccessContext standard(User user, StandardSession session, AuditContext auditContext) {
        return new AnalysisAccessContext(Mode.STANDARD_SESSION, user, session, auditContext);
    }

    public static AnalysisAccessContext admin(User user, AuditContext auditContext) {
        return new AnalysisAccessContext(Mode.ADMIN_JWT, user, null, auditContext);
    }

    public static AnalysisAccessContext standard(User user, StandardSession session) {
        return new AnalysisAccessContext(Mode.STANDARD_SESSION, user, session);
    }

    public static AnalysisAccessContext admin(User user) {
        return new AnalysisAccessContext(Mode.ADMIN_JWT, user, null);
    }

    public enum Mode {
        STANDARD_SESSION,
        ADMIN_JWT
    }
}
