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

@Entity
@Table(name = "\"TH_DOCUMENTO_LEGAL\"", schema = "\"USR_IDENTIPAT_IA\"")
@Getter
@Setter
@NoArgsConstructor
public class LegalDocumentHistory extends com.mnk.identipatia.audit.JpaAuditFields {
    @Id
    @Column(name = "\"CH_HASH_CONTENIDO\"", nullable = false, length = 64, columnDefinition = "char(64)")
    @JdbcTypeCode(Types.CHAR)
    private String contentSha256;

    @Column(name = "\"VC_TITULO\"", nullable = false, length = 255)
    private String title;

    @Column(name = "\"CL_CONTENIDO_HTML\"", nullable = false, columnDefinition = "text")
    private String contentHtml;

    @Column(name = "\"DT_FECHA_CAPTURA\"", nullable = false)
    private Instant capturedAt;
    @jakarta.persistence.Column(name = "\"DT_FECHA_INS\"", nullable = false, updatable = false)
    private java.time.Instant auditInsertedAt;

    @Override
    protected void setInsertionAuditAt(java.time.Instant at) { auditInsertedAt = at; }
}

