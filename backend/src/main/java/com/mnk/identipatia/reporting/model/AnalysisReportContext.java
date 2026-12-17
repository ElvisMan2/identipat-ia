package com.mnk.identipatia.reporting.model;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "\"TT_CONTEXTO_REPORTE\"", schema = "\"USR_IDENTIPAT_IA\"")
@Getter
@Setter
@NoArgsConstructor
public class AnalysisReportContext extends com.mnk.identipatia.audit.JpaAuditFields {
    @Id
    @Column(name = "\"UU_ID_ANALISIS\"", nullable = false)
    private UUID analysisId;

    @Column(name = "\"UU_ID_AVISO\"", nullable = false)
    private UUID disclaimerId;

    @Column(name = "\"VC_VERSION_REPORTE\"", nullable = false, length = 64)
    private String reportVersion;

    @Column(name = "\"DT_FECHA_INS\"", nullable = false, updatable = false)
    private Instant createdAt;
    @Override
    protected void setInsertionAuditAt(java.time.Instant at) { createdAt = at; }
}
