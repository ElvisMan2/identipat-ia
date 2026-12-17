package com.mnk.identipatia.analysis.model;

import com.fasterxml.jackson.databind.JsonNode;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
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
@Table(name = "\"TE_INVOCACION_IA\"", schema = "\"USR_IDENTIPAT_IA\"")
@Getter
@Setter
@NoArgsConstructor
public class AiInvocation extends com.mnk.identipatia.audit.JpaAuditFields {
    @Id
    @Column(name = "\"UU_ID_INVOCACION\"", nullable = false)
    private UUID invocationId;
    @Column(name = "\"UU_ID_ANALISIS\"", nullable = false)
    private UUID analysisId;
    @Column(name = "\"NU_NUMERO_INTENTO\"", nullable = false)
    private int attemptNumber;
    @Enumerated(EnumType.STRING)
    @Column(name = "\"VC_ESTADO\"", nullable = false, length = 20)
    private AiInvocationStatus status;
    @Column(name = "\"VC_PROVEEDOR\"", length = 64)
    private String provider;
    @Column(name = "\"VC_MODELO\"", length = 255)
    private String model;
    @Column(name = "\"VC_ID_SOLICITUD_PROVEEDOR\"", length = 255)
    private String providerRequestId;
    @Column(name = "\"VC_ID_PROMPT\"", nullable = false, length = 128)
    private String promptId;
    @Column(name = "\"VC_VERSION_PROMPT\"", nullable = false, length = 64)
    private String promptVersion;
    @Column(name = "\"VC_HASH_PLANTILLA\"", nullable = false, length = 64)
    private String templateHash;
    @Column(name = "\"VC_HASH_RENDERIZADO\"", nullable = false, length = 64)
    private String renderedHash;
    @Column(name = "\"CL_PROMPT_RENDERIZADO\"", nullable = false, columnDefinition = "text")
    private String renderedPromptSnapshot;
    @Column(name = "\"VC_ID_ESQUEMA_SALIDA\"", nullable = false, length = 128)
    private String outputSchemaId;
    @Column(name = "\"VC_VERSION_ESQUEMA_SALIDA\"", nullable = false, length = 64)
    private String outputSchemaVersion;
    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "\"JS_PARAMETROS_SOLICITUD\"", columnDefinition = "jsonb")
    private JsonNode requestParameters;
    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "\"JS_RESPUESTA_CRUDA\"", columnDefinition = "jsonb")
    private JsonNode rawProviderResponse;
    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "\"JS_RESPUESTA_ESTRUCTURADA\"", columnDefinition = "jsonb")
    private JsonNode structuredProviderResponse;
    @Column(name = "\"NU_TOKENS_ENTRADA\"")
    private Long inputTokens;
    @Column(name = "\"NU_TOKENS_SALIDA\"")
    private Long outputTokens;
    @Column(name = "\"NU_TOKENS_TOTAL\"")
    private Long totalTokens;
    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "\"JS_USO_TOKENS\"", columnDefinition = "jsonb")
    private JsonNode tokenUsage;
    @Column(name = "\"NU_LATENCIA_MS\"")
    private Long latencyMs;
    @Column(name = "\"VC_MOTIVO_FINALIZACION\"", length = 255)
    private String finishReason;
    @Column(name = "\"VC_CODIGO_ERROR\"", length = 64)
    private String errorCode;
    @Column(name = "\"VC_MENSAJE_ERROR\"", length = 512)
    private String errorMessage;
    @jakarta.persistence.Column(name = "\"BL_REINTENTABLE\"")
    private Boolean retryable;
    @Column(name = "\"DT_FECHA_INS\"", nullable = false, updatable = false)
    private Instant createdAt;
    @Column(name = "\"DT_FECHA_COMPLETADO\"")
    private Instant completedAt;
    @Override
    protected void setInsertionAuditAt(java.time.Instant at) { createdAt = at; }
}
