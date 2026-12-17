package com.mnk.identipatia.audit;

/** Future JPA entities may implement this contract in D; no current entity does. */
public interface AuditTarget {
    void setInsertionAudit(AuditStamp insertion);
    void setUpdateAudit(AuditStamp update);
}
