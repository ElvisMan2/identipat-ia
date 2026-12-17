package com.mnk.identipatia.guidance.model;

import com.mnk.identipatia.analysis.result.v2.ProtectionType;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "\"TE_VISUALIZACION_GUIA\"", schema = "\"USR_IDENTIPAT_IA\"")
@Getter
@Setter
@NoArgsConstructor
public class GuidanceView extends com.mnk.identipatia.audit.JpaAuditFields {
    @Id
    @Column(name = "\"UU_ID_VISUALIZACION\"", nullable = false)
    private UUID guidanceViewId;

    @Column(name = "\"UU_ID_ANALISIS\"", nullable = false)
    private UUID analysisId;

    @Enumerated(EnumType.STRING)
    @Column(name = "\"VC_TIPO_PROTECCION\"", nullable = false, length = 40)
    private ProtectionType protectionType;

    @Column(name = "\"NU_VERSION_GUIA\"", nullable = false)
    private Long guideVersion;

    @Column(name = "\"DT_PRIMERA_VISUALIZACION\"", nullable = false)
    private Instant firstViewedAt;
    @jakarta.persistence.Column(name = "\"DT_FECHA_INS\"", nullable = false, updatable = false)
    private java.time.Instant auditInsertedAt;

    @Override
    protected void setInsertionAuditAt(java.time.Instant at) { auditInsertedAt = at; }
}

