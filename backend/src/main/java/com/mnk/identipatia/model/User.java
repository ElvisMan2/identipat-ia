package com.mnk.identipatia.model;
import jakarta.persistence.*;
import lombok.*;

import java.time.LocalDate;
import java.time.LocalDateTime;

@Entity
@Table(name = "\"TM_USUARIO\"", schema = "\"USR_IDENTIPAT_IA\"")
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
public class User extends com.mnk.identipatia.audit.JpaAuditFields {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @jakarta.persistence.Column(name = "\"NU_ID_USUARIO\"")
    private Long userId;

    @jakarta.persistence.Column(name = "\"VC_CLAVE\"")
    private String password;

    @jakarta.persistence.Column(name = "\"VC_NOMBRES\"")
    private String firstName;
    @jakarta.persistence.Column(name = "\"VC_APELLIDO_PATERNO\"")
    private String paternalLastName;
    @jakarta.persistence.Column(name = "\"VC_APELLIDO_MATERNO\"")
    private String maternalLastName;
    @Column(name = "\"VC_DOCUMENTO_IDENTIDAD\"", nullable = false, unique = true)
    private String doi;
    @jakarta.persistence.Column(name = "\"VC_TIPO_DOCUMENTO\"")
    private String doiType;
    @jakarta.persistence.Column(name = "\"DT_FECHA_NACIMIENTO\"")
    private LocalDate birthDate;
    @jakarta.persistence.Column(name = "\"VC_GENERO\"")
    private String gender;
    @jakarta.persistence.Column(name = "\"VC_CORREO\"")
    private String email;
    @jakarta.persistence.Column(name = "\"VC_CELULAR\"")
    private String mobilePhone;
    @jakarta.persistence.Column(name = "\"VC_TIPO_USUARIO\"")
    private String userType;
    @jakarta.persistence.Column(name = "\"VC_PROFESION\"")
    private String profession;
    @Column(name = "\"VC_ESTADO\"", nullable = false, length = 1)
    private String status;
    @jakarta.persistence.Column(name = "\"DT_FECHA_INS\"", nullable = false, updatable = false)
    @jakarta.persistence.Convert(converter = UtcCreationDateConverter.class)
    private LocalDateTime creationDate;

    @Override
    protected void setInsertionAuditAt(java.time.Instant at) { creationDate = java.time.LocalDateTime.ofInstant(at, java.time.ZoneOffset.UTC); }
}
