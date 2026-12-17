package com.mnk.identipatia.analysis.model;

import com.fasterxml.jackson.databind.JsonNode;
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
@Table(name = "\"TT_ENTRADA_ANALISIS\"", schema = "\"USR_IDENTIPAT_IA\"")
@Getter
@Setter
@NoArgsConstructor
public class AnalysisInput extends com.mnk.identipatia.audit.JpaAuditFields {
    @Id
    @Column(name = "\"UU_ID_ANALISIS\"", nullable = false)
    private UUID analysisId;

    @Column(name = "\"CL_TEXTO_ORIGINAL\"", columnDefinition = "text")
    private String originalText;

    @Column(name = "\"CL_TEXTO_PROCESADO\"", columnDefinition = "text")
    private String processedText;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "\"JS_METADATA_ORIGEN\"", nullable = false, columnDefinition = "jsonb")
    private JsonNode sourceMetadata;

    @Column(name = "\"DT_FECHA_INS\"", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "\"DT_FECHA_PROCESAMIENTO\"")
    private Instant processedAt;
    @Override
    protected void setInsertionAuditAt(java.time.Instant at) { createdAt = at; }
}
