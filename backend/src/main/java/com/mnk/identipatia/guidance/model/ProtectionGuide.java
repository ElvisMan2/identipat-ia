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
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "\"TC_GUIA_PROTECCION\"", schema = "\"USR_IDENTIPAT_IA\"")
@Getter
@Setter
@NoArgsConstructor
public class ProtectionGuide extends com.mnk.identipatia.audit.JpaAuditFields {
    @Id
    @Column(name = "\"UU_ID_GUIA\"", nullable = false)
    private UUID guideId;

    @Enumerated(EnumType.STRING)
    @Column(name = "\"VC_TIPO_PROTECCION\"", nullable = false, length = 40)
    private ProtectionType protectionType;

    @Column(name = "\"NU_VERSION\"", nullable = false)
    private Long version;

    @Enumerated(EnumType.STRING)
    @Column(name = "\"VC_ESTADO\"", nullable = false, length = 16)
    private ProtectionGuideStatus status;

    @Column(name = "\"VC_DESCRIPCION_CORTA\"", nullable = false, length = 240)
    private String shortDescription;

    @Column(name = "\"CL_CONTENIDO_PASOS_HTML\"", nullable = false, columnDefinition = "text")
    private String nextStepsContentHtml;

    @JdbcTypeCode(SqlTypes.CHAR)
    @Column(name = "\"CH_HASH_CONTENIDO\"", nullable = false, length = 64, columnDefinition = "char(64)")
    private String contentSha256;

    @Enumerated(EnumType.STRING)
    @Column(name = "\"VC_ORIGEN_REGISTRO\"", nullable = false, length = 16)
    private ProtectionGuideSource createdSource;

    @Column(name = "\"NU_ID_USUARIO_CREADOR\"")
    private Long createdBy;

    @Column(name = "\"DT_FECHA_INS\"", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "\"NU_ID_USUARIO_EDITOR\"")
    private Long updatedBy;

    @Column(name = "\"DT_FECHA_EDICION\"")
    private Instant updatedAt;

    @Column(name = "\"NU_ID_USUARIO_ACTIVADOR\"")
    private Long activatedBy;

    @Column(name = "\"DT_FECHA_ACTIVACION\"")
    private Instant activatedAt;

    @Column(name = "\"DT_FECHA_RETIRO\"")
    private Instant retiredAt;

    @Column(name = "\"DT_ULTIMA_VERIFICACION\"")
    private Instant lastVerifiedAt;
    @Override
    protected void setInsertionAuditAt(java.time.Instant at) { createdAt = at; }
}
