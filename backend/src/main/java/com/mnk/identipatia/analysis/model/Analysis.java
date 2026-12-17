package com.mnk.identipatia.analysis.model;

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
@Table(name = "\"TT_ANALISIS\"", schema = "\"USR_IDENTIPAT_IA\"")
@Getter
@Setter
@NoArgsConstructor
public class Analysis extends com.mnk.identipatia.audit.JpaAuditFields {
    @Id
    @Column(name = "\"UU_ID_ANALISIS\"", nullable = false)
    private UUID analysisId;

    @Column(name = "\"NU_ID_USUARIO\"", nullable = false)
    private Long userId;

    /**
     * New access-context invariant: sessionId and termsAcceptanceId are both present
     * for STANDARD_SESSION analyses and both absent for ADMIN_JWT analyses.
     * The database retains consent_event_id only for legacy rows.
     */
    @Column(name = "\"UU_ID_SESION\"")
    private UUID sessionId;

    /** Legacy evidence reference retained only to read pre-F1.1B analyses. */
    @Deprecated(forRemoval = false)
    @Column(name = "\"UU_ID_EVENTO_CONSENTIMIENTO\"")
    private UUID consentEventId;

    @Column(name = "\"UU_ID_ACEPTACION\"")
    private UUID termsAcceptanceId;

    @Enumerated(EnumType.STRING)
    @Column(name = "\"VC_TIPO_ENTRADA\"", nullable = false, length = 16)
    private AnalysisInputType inputType;

    @Enumerated(EnumType.STRING)
    @Column(name = "\"VC_ESTADO\"", nullable = false, length = 20)
    private AnalysisStatus status;

    @Column(name = "\"DT_FECHA_INS\"", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "\"DT_FECHA_INICIO\"")
    private Instant startedAt;

    @Column(name = "\"DT_FECHA_COMPLETADO\"")
    private Instant completedAt;

    @Column(name = "\"DT_FECHA_FALLO\"")
    private Instant failedAt;

    @Column(name = "\"DT_ULTIMO_CAMBIO\"", nullable = false)
    private Instant updatedAt;

    @Column(name = "\"VC_CODIGO_FALLO\"", length = 64)
    private String failureCode;

    @Column(name = "\"VC_MENSAJE_FALLO\"", length = 512)
    private String failureMessage;

    @Column(name = "\"DT_PROXIMO_INTENTO\"")
    private Instant nextAttemptAt;

    @Column(name = "\"VC_PROPIETARIO_LEASE\"", length = 80)
    private String leaseOwner;

    @Column(name = "\"DT_FIN_LEASE\"")
    private Instant leaseUntil;
    @Override
    protected void setInsertionAuditAt(java.time.Instant at) { createdAt = at; }
}
