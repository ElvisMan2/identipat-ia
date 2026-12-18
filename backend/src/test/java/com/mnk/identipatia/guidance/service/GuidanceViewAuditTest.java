package com.mnk.identipatia.guidance.service;

import com.mnk.identipatia.analysis.model.Analysis;
import com.mnk.identipatia.analysis.result.v2.ProtectionType;
import com.mnk.identipatia.analysis.service.AnalysisAccessContext;
import com.mnk.identipatia.analysis.service.AnalysisAccessResolver;
import com.mnk.identipatia.audit.AuditContext;
import com.mnk.identipatia.audit.AuditContextException;
import com.mnk.identipatia.audit.AuditValuesFactory;
import com.mnk.identipatia.audit.ClientIpResolver;
import com.mnk.identipatia.audit.HttpAuditContextFactory;
import com.mnk.identipatia.guidance.controller.AnalysisGuidanceViewController;
import com.mnk.identipatia.guidance.dto.GuidanceViewRequest;
import com.mnk.identipatia.guidance.model.GuidanceView;
import com.mnk.identipatia.guidance.model.ProtectionGuide;
import com.mnk.identipatia.guidance.model.ProtectionGuideStatus;
import com.mnk.identipatia.guidance.repository.GuidanceViewRepository;
import com.mnk.identipatia.guidance.repository.ProtectionGuideRepository;
import com.mnk.identipatia.model.StandardSession;
import com.mnk.identipatia.model.User;
import org.junit.jupiter.api.Test;
import org.springframework.data.jpa.repository.Query;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.validation.BindingResult;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class GuidanceViewAuditTest {
    private static final Instant NOW = Instant.parse("2026-12-17T12:00:00Z");
    private final GuidanceAnalysisResolver analyses = mock(GuidanceAnalysisResolver.class);
    private final ProtectionGuideRepository guides = mock(ProtectionGuideRepository.class);
    private final GuidanceViewRepository views = mock(GuidanceViewRepository.class);
    private final GuidanceViewService service = new GuidanceViewService(analyses, guides, views,
            Clock.fixed(NOW, ZoneOffset.UTC),
            new AuditValuesFactory(Clock.fixed(NOW, ZoneOffset.UTC)));

    @Test
    void firstAndDuplicateViewUseValidatedOwnerAndKeepOriginalDate() {
        UUID analysisId = UUID.randomUUID();
        AnalysisAccessContext access = standardAccess();
        ProtectionGuide guide = new ProtectionGuide();
        guide.setProtectionType(ProtectionType.UTILITY_MODEL);
        guide.setVersion(2L);
        guide.setStatus(ProtectionGuideStatus.RETIRED);
        GuidanceView persisted = new GuidanceView();
        persisted.setAnalysisId(analysisId);
        persisted.setProtectionType(ProtectionType.UTILITY_MODEL);
        persisted.setGuideVersion(2L);
        persisted.setFirstViewedAt(NOW.minusSeconds(60));
        when(analyses.resolve(access, analysisId))
                .thenReturn(new GuidanceAnalysisResolver.ResolvedAnalysis(new Analysis(), List.of()));
        when(analyses.requireOption(any(), eq(ProtectionType.UTILITY_MODEL)))
                .thenReturn(new GuidanceAnalysisResolver.Option(ProtectionType.UTILITY_MODEL, "LIKELY"));
        when(guides.findByProtectionTypeAndVersion(ProtectionType.UTILITY_MODEL, 2L))
                .thenReturn(Optional.of(guide));
        when(views.insertIfAbsent(any(), any(), anyString(), anyLong(), any(), anyString(), any(), anyString()))
                .thenReturn(1, 0);
        when(views.findByAnalysisIdAndProtectionTypeAndGuideVersion(
                analysisId, ProtectionType.UTILITY_MODEL, 2L)).thenReturn(Optional.of(persisted));
        AuditContext actor = AuditContext.standard(17, "192.0.2.7");

        var first = service.record(access, analysisId, "UTILITY_MODEL", 2L, actor);
        var duplicate = service.record(access, analysisId, "UTILITY_MODEL", 2L, actor);

        assertEquals(NOW.minusSeconds(60), first.firstViewedAt());
        assertEquals(first.firstViewedAt(), duplicate.firstViewedAt());
        verify(views, times(2)).insertIfAbsent(any(), eq(analysisId), eq("UTILITY_MODEL"), eq(2L),
                eq(NOW), eq("STD:17"), eq(NOW), eq("192.0.2.7"));
        verify(views, never()).save(any());
    }

    @Test
    void actorMustMatchValidatedStandardSessionBeforeAnyWrite() {
        AnalysisAccessContext access = standardAccess();
        UUID analysisId = UUID.randomUUID();
        assertThrows(AuditContextException.class, () -> service.record(access, analysisId,
                "UTILITY_MODEL", 2L, AuditContext.standard(18, "192.0.2.7")));
        assertThrows(AuditContextException.class, () -> service.record(access, analysisId,
                "UTILITY_MODEL", 2L, null));
        User other = new User();
        other.setUserId(18L);
        assertThrows(AuditContextException.class, () -> service.record(
                AnalysisAccessContext.standard(other, access.session()), analysisId,
                "UTILITY_MODEL", 2L, AuditContext.standard(18, "192.0.2.7")));
        verifyNoInteractions(analyses, guides, views);
    }

    @Test
    void controllerDerivesAuditIpAfterSessionResolution() {
        AnalysisAccessResolver accessResolver = mock(AnalysisAccessResolver.class);
        GuidanceViewService recording = mock(GuidanceViewService.class);
        var controller = new AnalysisGuidanceViewController(recording, accessResolver,
                new HttpAuditContextFactory(new ClientIpResolver(List.of())));
        var request = new MockHttpServletRequest();
        request.setRemoteAddr("192.0.2.7");
        request.addHeader("X-Forwarded-For", "198.51.100.9");
        BindingResult binding = mock(BindingResult.class);
        AnalysisAccessContext access = standardAccess();
        when(accessResolver.resolve(request, null)).thenReturn(access);
        UUID analysisId = UUID.randomUUID();

        controller.record(analysisId, "UTILITY_MODEL", new GuidanceViewRequest(2L),
                binding, request, null);

        verify(recording).record(access, analysisId, "UTILITY_MODEL", 2L,
                AuditContext.standard(17, "192.0.2.7"));
    }

    @Test
    void nativeViewInsertQuotesV18ColumnsAndKeepsConflictNoOp() throws Exception {
        String sql = GuidanceViewRepository.class.getMethod("insertIfAbsent", UUID.class, UUID.class,
                String.class, long.class, Instant.class, String.class, Instant.class, String.class)
                .getAnnotation(Query.class).value();
        assertTrue(sql.contains("\"USR_IDENTIPAT_IA\".\"TE_VISUALIZACION_GUIA\""));
        for (String column : List.of("UU_ID_VISUALIZACION", "UU_ID_ANALISIS", "VC_TIPO_PROTECCION",
                "NU_VERSION_GUIA", "DT_PRIMERA_VISUALIZACION", "VC_USR_INS", "DT_FECHA_INS",
                "VC_HOST_INS", "VC_USR_UPD", "DT_FECHA_UPD", "VC_HOST_UPD")) {
            assertTrue(sql.contains("\"" + column + "\""), column);
        }
        assertTrue(sql.contains("cast(:protectionType as varchar)"));
        assertTrue(sql.contains("NULL, NULL, NULL"));
        assertTrue(sql.contains("ON CONFLICT (\"UU_ID_ANALISIS\", \"VC_TIPO_PROTECCION\", "
                + "\"NU_VERSION_GUIA\") DO NOTHING"));
    }

    private static AnalysisAccessContext standardAccess() {
        User user = new User();
        user.setUserId(17L);
        StandardSession session = new StandardSession();
        session.setUser(user);
        session.setSessionId(UUID.randomUUID());
        return AnalysisAccessContext.standard(user, session);
    }
}
