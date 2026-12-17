package com.mnk.identipatia.audit;

import java.time.Instant;

/** One complete triplet; the factory takes one clock reading per operation. */
public record AuditStamp(String actor, Instant at, String host) {
    public AuditStamp {
        AuditContext.validate(actor, 35, "actor");
        if (at == null) {
            throw new AuditContextException("Audit time is required");
        }
        AuditContext.validate(host, 80, "host");
    }
}
