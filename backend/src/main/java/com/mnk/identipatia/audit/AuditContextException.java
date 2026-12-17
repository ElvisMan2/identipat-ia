package com.mnk.identipatia.audit;

/** Deliberately excludes rejected actor, host and request data from its message. */
public final class AuditContextException extends IllegalArgumentException {
    public AuditContextException(String reason) {
        super(reason);
    }
}
