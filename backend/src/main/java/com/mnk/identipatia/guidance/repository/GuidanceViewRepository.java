package com.mnk.identipatia.guidance.repository;

import com.mnk.identipatia.analysis.result.v2.ProtectionType;
import com.mnk.identipatia.guidance.model.GuidanceView;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.Instant;
import java.util.Collection;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

public interface GuidanceViewRepository extends JpaRepository<GuidanceView, UUID> {
    Optional<GuidanceView> findByAnalysisIdAndProtectionTypeAndGuideVersion(
            UUID analysisId, ProtectionType protectionType, Long guideVersion);

    @Modifying
    @Query(value = """
            INSERT INTO "USR_IDENTIPAT_IA"."TE_VISUALIZACION_GUIA"
                ("UU_ID_VISUALIZACION", "UU_ID_ANALISIS", "VC_TIPO_PROTECCION",
                 "NU_VERSION_GUIA", "DT_PRIMERA_VISUALIZACION",
                 "VC_USR_INS", "DT_FECHA_INS", "VC_HOST_INS",
                 "VC_USR_UPD", "DT_FECHA_UPD", "VC_HOST_UPD")
            VALUES (:guidanceViewId, :analysisId, cast(:protectionType as varchar),
                    :guideVersion, :firstViewedAt,
                    :insertionActor, :insertionAt, :insertionHost,
                    NULL, NULL, NULL)
            ON CONFLICT ("UU_ID_ANALISIS", "VC_TIPO_PROTECCION", "NU_VERSION_GUIA") DO NOTHING
            """, nativeQuery = true)
    int insertIfAbsent(@Param("guidanceViewId") UUID guidanceViewId,
            @Param("analysisId") UUID analysisId,
            @Param("protectionType") String protectionType,
            @Param("guideVersion") long guideVersion,
            @Param("firstViewedAt") Instant firstViewedAt,
            @Param("insertionActor") String insertionActor,
            @Param("insertionAt") Instant insertionAt,
            @Param("insertionHost") String insertionHost);

    @Query("""
            select distinct view.analysisId
            from GuidanceView view
            where view.analysisId in :analysisIds
            """)
    Set<UUID> findDistinctAnalysisIdsByAnalysisIdIn(Collection<UUID> analysisIds);
}

