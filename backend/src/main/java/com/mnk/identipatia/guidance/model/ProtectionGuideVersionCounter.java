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

@Entity
@Table(name = "\"TG_CONTADOR_VERSION_GUIA\"", schema = "\"USR_IDENTIPAT_IA\"")
@Getter
@Setter
@NoArgsConstructor
public class ProtectionGuideVersionCounter extends com.mnk.identipatia.audit.JpaAuditFields {
    @Id
    @Enumerated(EnumType.STRING)
    @Column(name = "\"VC_TIPO_PROTECCION\"", nullable = false, length = 40)
    private ProtectionType protectionType;

    @Column(name = "\"NU_SIGUIENTE_VERSION\"", nullable = false)
    private Long nextVersion;
    @jakarta.persistence.Column(name = "\"DT_FECHA_INS\"", nullable = false, updatable = false)
    private java.time.Instant auditInsertedAt;

    @Override
    protected void setInsertionAuditAt(java.time.Instant at) { auditInsertedAt = at; }
}
