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
@Table(name = "\"TG_DOCUMENTO_LEGAL\"", schema = "\"USR_IDENTIPAT_IA\"")
@Getter
@Setter
@NoArgsConstructor
public class LegalDocument extends com.mnk.identipatia.audit.JpaAuditFields {
    @Id
    @Column(name = "\"UU_ID_DOCUMENTO_LEGAL\"", nullable = false)
    private UUID documentId;

    @Column(name = "\"NU_CLAVE_UNICA\"", nullable = false, insertable = false, updatable = false)
    private short singletonKey;

    @Column(name = "\"VC_TITULO\"", nullable = false, length = 255)
    private String title;

    @Column(name = "\"CL_CONTENIDO_HTML\"", nullable = false, columnDefinition = "text")
    private String contentHtml;

    @Column(name = "\"CH_HASH_CONTENIDO\"", nullable = false, length = 64, columnDefinition = "char(64)")
    @JdbcTypeCode(Types.CHAR)
    private String contentSha256;

    @Column(name = "\"NU_ID_USUARIO_EDITOR\"")
    private Long updatedBy;

    @Column(name = "\"DT_FECHA_VIGENCIA\"", nullable = false)
    private Instant updatedAt;
    @jakarta.persistence.Column(name = "\"DT_FECHA_INS\"", nullable = false, updatable = false)
    private java.time.Instant auditInsertedAt;

    @Override
    protected void setInsertionAuditAt(java.time.Instant at) { auditInsertedAt = at; }
}

