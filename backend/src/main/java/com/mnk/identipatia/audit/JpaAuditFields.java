package com.mnk.identipatia.audit;

import jakarta.persistence.Column;
import jakarta.persistence.MappedSuperclass;

import java.time.Instant;

/** Shared physical audit fields. The insertion timestamp is mapped by each entity so
 * existing createdAt/creationDate JPA paths remain available. */
@MappedSuperclass
public abstract class JpaAuditFields implements AuditTarget {
    @Column(name = "\"VC_USR_INS\"", nullable = false, length = 35, updatable = false)
    private String insertionActor;

    @Column(name = "\"VC_HOST_INS\"", nullable = false, length = 80, updatable = false)
    private String insertionHost;

    @Column(name = "\"VC_USR_UPD\"", length = 35)
    private String updateActor;

    @Column(name = "\"DT_FECHA_UPD\"")
    private Instant updateAt;

    @Column(name = "\"VC_HOST_UPD\"", length = 80)
    private String updateHost;

    protected abstract void setInsertionAuditAt(Instant at);

    @Override
    public final void setInsertionAudit(AuditStamp insertion) {
        if (insertion == null) {
            throw new AuditContextException("Insertion audit is required");
        }
        insertionActor = insertion.actor();
        insertionHost = insertion.host();
        setInsertionAuditAt(insertion.at());
    }

    @Override
    public final void setUpdateAudit(AuditStamp update) {
        updateActor = update == null ? null : update.actor();
        updateAt = update == null ? null : update.at();
        updateHost = update == null ? null : update.host();
    }
}
