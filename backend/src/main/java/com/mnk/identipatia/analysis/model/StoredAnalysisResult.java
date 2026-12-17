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
@Table(name = "\"TT_RESULTADO_ANALISIS\"", schema = "\"USR_IDENTIPAT_IA\"")
@Getter
@Setter
@NoArgsConstructor
public class StoredAnalysisResult extends com.mnk.identipatia.audit.JpaAuditFields {
    @Id
    @Column(name = "\"UU_ID_ANALISIS\"", nullable = false)
    private UUID analysisId;
    @Column(name = "\"VC_VERSION_ESQUEMA\"", nullable = false, length = 128)
    private String schemaVersion;
    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "\"JS_RESULTADO\"", nullable = false, columnDefinition = "jsonb")
    private JsonNode resultJson;
    @Column(name = "\"DT_FECHA_INS\"", nullable = false, updatable = false)
    private Instant createdAt;
    @Override
    protected void setInsertionAuditAt(java.time.Instant at) { createdAt = at; }
}
