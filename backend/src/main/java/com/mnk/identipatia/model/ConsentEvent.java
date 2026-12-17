package com.mnk.identipatia.model;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.FetchType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "\"TH_EVENTO_CONSENTIMIENTO\"", schema = "\"USR_IDENTIPAT_IA\"")
@Getter
@Setter
@NoArgsConstructor
public class ConsentEvent extends com.mnk.identipatia.audit.JpaAuditFields {

    @Id
    @Column(name = "\"UU_ID_EVENTO_CONSENTIMIENTO\"", nullable = false)
    private UUID consentEventId;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "\"UU_ID_SESION\"", nullable = false, referencedColumnName = "\"UU_ID_SESION\"")
    private StandardSession session;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "\"NU_ID_USUARIO\"", nullable = false, referencedColumnName = "\"NU_ID_USUARIO\"")
    private User user;

    @Column(name = "\"VC_VERSION_CONSENTIMIENTO\"", nullable = false, length = 128)
    private String consentVersion;

    @Column(name = "\"VC_HASH_DOCUMENTO\"", nullable = false, length = 64)
    private String consentDocumentHash;

    @Enumerated(EnumType.STRING)
    @Column(name = "\"VC_DECISION\"", nullable = false, length = 16)
    private ConsentDecision decision;

    @Column(name = "\"VC_ORIGEN\"", length = 32)
    private String source;

    @Column(name = "\"DT_FECHA_DECISION\"", nullable = false)
    private Instant decidedAt;
    @jakarta.persistence.Column(name = "\"DT_FECHA_INS\"", nullable = false, updatable = false)
    private java.time.Instant auditInsertedAt;

    @Override
    protected void setInsertionAuditAt(java.time.Instant at) { auditInsertedAt = at; }
}
