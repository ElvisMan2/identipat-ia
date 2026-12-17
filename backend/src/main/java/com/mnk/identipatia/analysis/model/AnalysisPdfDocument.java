package com.mnk.identipatia.analysis.model;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "\"TT_DOCUMENTO_PDF_ANALISIS\"", schema = "\"USR_IDENTIPAT_IA\"")
@Getter
@Setter
@NoArgsConstructor
public class AnalysisPdfDocument extends com.mnk.identipatia.audit.JpaAuditFields {
    @Id
    @Column(name = "\"UU_ID_ANALISIS\"", nullable = false)
    private UUID analysisId;

    @JdbcTypeCode(SqlTypes.VARBINARY)
    @Column(name = "\"BY_CONTENIDO\"", nullable = false, columnDefinition = "bytea")
    private byte[] content;

    @Column(name = "\"VC_TIPO_MEDIA\"", nullable = false, length = 100)
    private String mediaType;

    @Column(name = "\"NU_TAMANO_BYTES\"", nullable = false)
    private long sizeBytes;

    @Column(name = "\"VC_SHA256\"", nullable = false, length = 64)
    private String sha256;

    @Column(name = "\"DT_FECHA_INS\"", nullable = false, updatable = false)
    private Instant createdAt;
    @Override
    protected void setInsertionAuditAt(java.time.Instant at) { createdAt = at; }
}
