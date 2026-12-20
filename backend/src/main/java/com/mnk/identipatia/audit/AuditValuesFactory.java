package com.mnk.identipatia.audit;

import java.time.Clock;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;

public final class AuditValuesFactory {
    private final Clock clock;

    public AuditValuesFactory(Clock clock) {
        if (clock == null || !ZoneOffset.UTC.equals(clock.getZone().normalized())) {
            throw new AuditContextException("Audit UTC clock is required");
        }
        this.clock = clock;
    }

    public AuditStamp insertion(AuditContext context) {
        return stamp(context);
    }

    public AuditStamp update(AuditContext context) {
        if (context != null && (context.origin() == AuditOrigin.REGISTRATION
                || context.origin() == AuditOrigin.PREAUTHENTICATION
                || "BST:LEGAL_BOOTSTRAP".equals(context.actor()))) {
            throw new AuditContextException("Insert-only actor cannot update audit fields");
        }
        return stamp(context);
    }

    private AuditStamp stamp(AuditContext context) {
        if (context == null) {
            throw new AuditContextException("Audit context is required");
        }
        // Both audit adapters persist these instants in microsecond-precision PostgreSQL columns.
        return new AuditStamp(context.actor(), clock.instant().truncatedTo(ChronoUnit.MICROS), context.host());
    }
}
