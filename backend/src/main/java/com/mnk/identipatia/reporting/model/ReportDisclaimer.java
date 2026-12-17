package com.mnk.identipatia.reporting.model;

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
@Table(name = "\"TG_AVISO_REPORTE\"", schema = "\"USR_IDENTIPAT_IA\"")
@Getter
@Setter
@NoArgsConstructor
public class ReportDisclaimer extends com.mnk.identipatia.audit.JpaAuditFields {
    @Id
    @Column(name = "\"UU_ID_AVISO\"", nullable = false)
    private UUID disclaimerId;

    @Column(name = "\"NU_VERSION\"", nullable = false, unique = true)
    private Long version;

    @Column(name = "\"VC_TITULO\"", nullable = false, length = 120)
    private String title;

    @Column(name = "\"CL_CONTENIDO\"", nullable = false, columnDefinition = "text")
    private String content;

    @JdbcTypeCode(SqlTypes.CHAR)
    @Column(name = "\"CH_HASH_CONTENIDO\"", nullable = false, length = 64, columnDefinition = "char(64)")
    private String contentSha256;

    @Enumerated(EnumType.STRING)
    @Column(name = "\"VC_ESTADO\"", nullable = false, length = 16)
    private ReportDisclaimerStatus status;

    @Enumerated(EnumType.STRING)
    @Column(name = "\"VC_ORIGEN_REGISTRO\"", nullable = false, length = 16)
    private ReportDisclaimerSource createdSource;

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
    @Override
    protected void setInsertionAuditAt(java.time.Instant at) { createdAt = at; }
}
