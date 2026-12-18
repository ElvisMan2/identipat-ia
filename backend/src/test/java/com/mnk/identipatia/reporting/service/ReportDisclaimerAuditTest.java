package com.mnk.identipatia.reporting.service;

import com.mnk.identipatia.audit.AuditContext;
import com.mnk.identipatia.audit.AuditContextException;
import com.mnk.identipatia.audit.AuditStamp;
import com.mnk.identipatia.audit.AuditValuesFactory;
import com.mnk.identipatia.audit.JpaAuditAdapter;
import com.mnk.identipatia.model.User;
import com.mnk.identipatia.repository.UserRepository;
import com.mnk.identipatia.reporting.dto.DisclaimerUpsertRequest;
import com.mnk.identipatia.reporting.model.ReportDisclaimer;
import com.mnk.identipatia.reporting.model.ReportDisclaimerStatus;
import com.mnk.identipatia.reporting.repository.ReportDisclaimerRepository;
import org.junit.jupiter.api.Test;
import org.springframework.data.jpa.repository.Query;
import org.springframework.security.core.Authentication;
import org.springframework.test.util.ReflectionTestUtils;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

class ReportDisclaimerAuditTest {
    private static final Instant NOW = Instant.parse("2026-12-17T12:00:00Z");
    private static final AuditContext ADMIN = AuditContext.admin(42, "192.0.2.7");
    private final ReportDisclaimerRepository disclaimers = mock(ReportDisclaimerRepository.class);
    private final UserRepository users = mock(UserRepository.class);
    private final Clock clock = Clock.fixed(NOW, ZoneOffset.UTC);
    private final ReportDisclaimerService service = new ReportDisclaimerService(disclaimers, users, clock,
            new JpaAuditAdapter(new AuditValuesFactory(clock)));

    @Test
    void draftInsertUsesSequenceAndCanonicalInsertionTriplet() {
        when(disclaimers.nextVersion()).thenReturn(2L);
        when(disclaimers.save(any(ReportDisclaimer.class))).thenAnswer(call -> call.getArgument(0));

        var created = service.create(new DisclaimerUpsertRequest("Título nuevo", "Contenido nuevo"),
                authentication(), ADMIN);

        assertEquals(2L, created.version());
        var saved = org.mockito.ArgumentCaptor.forClass(ReportDisclaimer.class);
        verify(disclaimers).save(saved.capture());
        assertEquals("ADM:42", audit(saved.getValue(), "insertionActor"));
        assertEquals("192.0.2.7", audit(saved.getValue(), "insertionHost"));
        assertEquals(NOW, saved.getValue().getCreatedAt());
        assertNull(audit(saved.getValue(), "updateActor"));
        verify(disclaimers).nextVersion();
    }

    @Test
    void unchangedDraftDoesNotStampUpdateButChangedContentDoes() {
        ReportDisclaimer draft = disclaimer(ReportDisclaimerStatus.DRAFT);
        when(disclaimers.findByIdForUpdate(draft.getDisclaimerId())).thenReturn(Optional.of(draft));
        Authentication auth = authentication();

        service.update(draft.getDisclaimerId(), new DisclaimerUpsertRequest("Título", "Contenido"), auth, ADMIN);
        assertNull(audit(draft, "updateActor"));
        assertNull(draft.getUpdatedAt());

        service.update(draft.getDisclaimerId(), new DisclaimerUpsertRequest("Título", "Contenido nuevo"),
                auth, ADMIN);
        assertEquals("ADM:42", audit(draft, "updateActor"));
        assertEquals(NOW, audit(draft, "updateAt"));
        assertEquals("192.0.2.7", audit(draft, "updateHost"));
        assertEquals(NOW, draft.getUpdatedAt());
        assertEquals("BST:REPORT_BOOTSTRAP", audit(draft, "insertionActor"));
    }

    @Test
    void activationAuditsBothRetirementAndPromotion() {
        ReportDisclaimer current = disclaimer(ReportDisclaimerStatus.ACTIVE);
        ReportDisclaimer target = disclaimer(ReportDisclaimerStatus.DRAFT);
        when(disclaimers.lockAllInStableOrder()).thenReturn(List.of(current, target));

        service.activate(target.getDisclaimerId(), authentication(), ADMIN);

        assertEquals(ReportDisclaimerStatus.RETIRED, current.getStatus());
        assertEquals(NOW, current.getRetiredAt());
        assertEquals(ReportDisclaimerStatus.ACTIVE, target.getStatus());
        assertEquals(NOW, target.getActivatedAt());
        for (ReportDisclaimer row : List.of(current, target)) {
            assertEquals("BST:REPORT_BOOTSTRAP", audit(row, "insertionActor"));
            assertEquals("ADM:42", audit(row, "updateActor"));
            assertEquals(NOW, audit(row, "updateAt"));
            assertEquals("192.0.2.7", audit(row, "updateHost"));
        }
        verify(disclaimers).saveAndFlush(current);
    }

    @Test
    void wrongAdminContextCannotConsumeSequence() {
        assertThrows(AuditContextException.class, () -> service.create(
                new DisclaimerUpsertRequest("Título", "Contenido"), authentication(),
                AuditContext.admin(43, "192.0.2.7")));
        verifyNoInteractions(disclaimers);
    }

    @Test
    void nextVersionUsesQualifiedV18SequenceWithoutReset() throws Exception {
        String sql = ReportDisclaimerRepository.class.getMethod("nextVersion").getAnnotation(Query.class).value();
        assertEquals("select nextval('\"USR_IDENTIPAT_IA\".\"SEQ_TG_AVISO_REP_NU_VERSION\"'::regclass)", sql);
    }

    private Authentication authentication() {
        Authentication auth = mock(Authentication.class);
        User admin = new User();
        admin.setUserId(42L);
        admin.setUserType("ADMIN");
        admin.setStatus("A");
        when(auth.isAuthenticated()).thenReturn(true);
        when(auth.getName()).thenReturn("admin");
        when(users.findByDoi("admin")).thenReturn(Optional.of(admin));
        return auth;
    }

    private static ReportDisclaimer disclaimer(ReportDisclaimerStatus status) {
        ReportDisclaimer row = new ReportDisclaimer();
        row.setDisclaimerId(UUID.randomUUID());
        row.setVersion(status == ReportDisclaimerStatus.ACTIVE ? 1L : 2L);
        row.setTitle("Título");
        row.setContent("Contenido");
        row.setStatus(status);
        row.setInsertionAudit(new AuditStamp("BST:REPORT_BOOTSTRAP", NOW.minusSeconds(3600), "worker-01"));
        return row;
    }

    private static Object audit(Object target, String field) {
        return ReflectionTestUtils.getField(target, field);
    }
}
