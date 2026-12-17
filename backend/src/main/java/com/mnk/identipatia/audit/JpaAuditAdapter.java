package com.mnk.identipatia.audit;

/** Explicit future service invocation, with no entity listener or global registration. */
public final class JpaAuditAdapter {
    private final AuditValuesFactory values;

    public JpaAuditAdapter(AuditValuesFactory values) {
        if (values == null) {
            throw new AuditContextException("Audit values factory is required");
        }
        this.values = values;
    }

    public void insert(AuditTarget target, AuditContext context) {
        if (target == null) {
            throw new AuditContextException("Audit target is required");
        }
        target.setInsertionAudit(values.insertion(context));
        target.setUpdateAudit(null);
    }

    public void update(AuditTarget target, AuditContext context) {
        if (target == null) {
            throw new AuditContextException("Audit target is required");
        }
        target.setUpdateAudit(values.update(context));
    }
}
