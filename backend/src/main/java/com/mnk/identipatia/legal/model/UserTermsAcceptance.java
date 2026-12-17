package com.mnk.identipatia.legal.model;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import org.hibernate.annotations.JdbcTypeCode;

import java.time.Instant;
import java.sql.Types;
import java.util.UUID;

@Entity
@Table(name = "\"TH_ACEPTACION_TERMINOS\"", schema = "\"USR_IDENTIPAT_IA\"")
@Getter
@Setter
@NoArgsConstructor
public class UserTermsAcceptance extends com.mnk.identipatia.audit.JpaAuditFields {
    @Id
    @Column(name = "\"UU_ID_ACEPTACION\"", nullable = false)
    private UUID acceptanceId;

    @Column(name = "\"NU_ID_USUARIO\"", nullable = false)
    private Long userId;

    @Column(name = "\"CH_HASH_CONTENIDO_ACEPTADO\"", nullable = false, length = 64, columnDefinition = "char(64)")
    @JdbcTypeCode(Types.CHAR)
    private String acceptedContentSha256;

    @Column(name = "\"DT_VIGENCIA_ACEPTADA\"", nullable = false)
    private Instant acceptedDocumentUpdatedAt;

    @Column(name = "\"DT_FECHA_ACEPTACION\"", nullable = false)
    private Instant acceptedAt;

    @Column(name = "\"VC_ORIGEN\"", nullable = false, length = 32)
    private String source;
    @jakarta.persistence.Column(name = "\"DT_FECHA_INS\"", nullable = false, updatable = false)
    private java.time.Instant auditInsertedAt;

    @Override
    protected void setInsertionAuditAt(java.time.Instant at) { auditInsertedAt = at; }
}

