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
@Table(name = "\"TT_DOCUMENTO_IMAGEN_ANALISIS\"", schema = "\"USR_IDENTIPAT_IA\"")
@Getter
@Setter
@NoArgsConstructor
public class AnalysisImageDocument extends com.mnk.identipatia.audit.JpaAuditFields {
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

    @Column(name = "\"VC_SHA256_ORIGINAL\"", nullable = false, length = 64)
    private String originalSha256;

    @Column(name = "\"NU_TAMANO_ORIGINAL_BYTES\"", nullable = false)
    private long originalSizeBytes;

    @Column(name = "\"NU_ANCHO\"", nullable = false)
    private int width;

    @Column(name = "\"NU_ALTO\"", nullable = false)
    private int height;

    @Column(name = "\"VC_VERSION_NORMALIZACION\"", nullable = false, length = 32)
    private String normalizationVersion;

    @Column(name = "\"DT_FECHA_INS\"", nullable = false, updatable = false)
    private Instant createdAt;
    @Override
    protected void setInsertionAuditAt(java.time.Instant at) { createdAt = at; }
}
