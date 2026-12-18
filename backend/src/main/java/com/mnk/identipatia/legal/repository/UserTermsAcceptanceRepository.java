package com.mnk.identipatia.legal.repository;

import com.mnk.identipatia.legal.model.UserTermsAcceptance;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

public interface UserTermsAcceptanceRepository extends JpaRepository<UserTermsAcceptance, UUID> {
    Optional<UserTermsAcceptance> findByUserIdAndAcceptedContentSha256AndAcceptedDocumentUpdatedAt(
            Long userId, String contentSha256, Instant documentUpdatedAt);

    boolean existsByUserId(Long userId);

    @Modifying
    @Query(value = """
            INSERT INTO "USR_IDENTIPAT_IA"."TH_ACEPTACION_TERMINOS"
                ("UU_ID_ACEPTACION", "NU_ID_USUARIO", "CH_HASH_CONTENIDO_ACEPTADO",
                 "DT_VIGENCIA_ACEPTADA", "DT_FECHA_ACEPTACION", "VC_ORIGEN",
                 "VC_USR_INS", "DT_FECHA_INS", "VC_HOST_INS",
                 "VC_USR_UPD", "DT_FECHA_UPD", "VC_HOST_UPD")
            VALUES (:acceptanceId, :userId, :contentHash,
                    :documentUpdatedAt, :acceptedAt, :source,
                    :insertionActor, :insertionAt, :insertionHost,
                    NULL, NULL, NULL)
            ON CONFLICT ("NU_ID_USUARIO", "CH_HASH_CONTENIDO_ACEPTADO", "DT_VIGENCIA_ACEPTADA") DO NOTHING
            """, nativeQuery = true)
    int insertIfAbsent(@Param("acceptanceId") UUID acceptanceId,
            @Param("userId") Long userId,
            @Param("contentHash") String contentHash,
            @Param("documentUpdatedAt") Instant documentUpdatedAt,
            @Param("acceptedAt") Instant acceptedAt,
            @Param("source") String source,
            @Param("insertionActor") String insertionActor,
            @Param("insertionAt") Instant insertionAt,
            @Param("insertionHost") String insertionHost);
}

