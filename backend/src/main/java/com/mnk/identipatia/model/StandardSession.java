package com.mnk.identipatia.model;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.FetchType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "\"TE_SESION_ESTANDAR\"", schema = "\"USR_IDENTIPAT_IA\"")
@Getter
@Setter
@NoArgsConstructor
public class StandardSession extends com.mnk.identipatia.audit.JpaAuditFields {

    @Id
    @Column(name = "\"UU_ID_SESION\"", nullable = false)
    private UUID sessionId;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "\"NU_ID_USUARIO\"", nullable = false, referencedColumnName = "\"NU_ID_USUARIO\"")
    private User user;

    @Column(name = "\"BY_HASH_TOKEN\"", nullable = false, unique = true)
    private byte[] tokenHash;

    @Enumerated(EnumType.STRING)
    @Column(name = "\"VC_ESTADO\"", nullable = false, length = 16)
    private StandardSessionStatus status;

    @Column(name = "\"DT_FECHA_INS\"", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "\"DT_ULTIMA_ACTIVIDAD\"", nullable = false)
    private Instant lastActivityAt;

    @Column(name = "\"DT_FECHA_EXPIRACION\"", nullable = false)
    private Instant expiresAt;

    @Column(name = "\"DT_EXPIRACION_ABSOLUTA\"", nullable = false)
    private Instant absoluteExpiresAt;

    @Column(name = "\"DT_FECHA_CIERRE\"")
    private Instant closedAt;

    @Enumerated(EnumType.STRING)
    @Column(name = "\"VC_MOTIVO_CIERRE\"", length = 32)
    private StandardSessionCloseReason closeReason;
    @Override
    protected void setInsertionAuditAt(java.time.Instant at) { createdAt = at; }
}
