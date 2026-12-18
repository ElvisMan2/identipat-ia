package com.mnk.identipatia.guidance.service;

import com.mnk.identipatia.analysis.result.v2.ProtectionType;
import com.mnk.identipatia.audit.AuditContext;
import com.mnk.identipatia.audit.AuditContextException;
import com.mnk.identipatia.audit.AuditStamp;
import com.mnk.identipatia.audit.AuditValuesFactory;
import com.mnk.identipatia.audit.JpaAuditAdapter;
import com.mnk.identipatia.guidance.dto.ProtectionGuideCreateRequest;
import com.mnk.identipatia.guidance.dto.ProtectionGuideUpdateRequest;
import com.mnk.identipatia.guidance.model.ProtectionGuide;
import com.mnk.identipatia.guidance.model.ProtectionGuideStatus;
import com.mnk.identipatia.guidance.model.ProtectionGuideVersionCounter;
import com.mnk.identipatia.guidance.repository.ProtectionGuideRepository;
import com.mnk.identipatia.guidance.repository.ProtectionGuideVersionCounterRepository;
import com.mnk.identipatia.model.User;
import com.mnk.identipatia.repository.UserRepository;
import org.junit.jupiter.api.Test;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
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

class ProtectionGuideAuditTest {
    private static final Instant NOW = Instant.parse("2026-12-17T12:00:00Z");
    private static final String DESCRIPTION = "Protege mejoras funcionales con valor práctico verificable.";
    private static final String HTML = "<p>Contenido institucional seguro.</p>";
    private static final AuditContext ADMIN = AuditContext.admin(42, "192.0.2.7");
    private final ProtectionGuideRepository guides = mock(ProtectionGuideRepository.class);
    private final ProtectionGuideVersionCounterRepository counters = mock(ProtectionGuideVersionCounterRepository.class);
    private final UserRepository users = mock(UserRepository.class);
    private final Clock clock = Clock.fixed(NOW, ZoneOffset.UTC);
    private final JpaAuditAdapter adapter = new JpaAuditAdapter(new AuditValuesFactory(clock));
    private final ProtectionGuideVersionService versions = new ProtectionGuideVersionService(counters, adapter);
    private final ProtectionGuideService service = new ProtectionGuideService(guides, versions,
            new ProtectionGuideSanitizer(), new ProtectionGuideContentHasher(), users, clock, adapter);

    @Test
    void creationUpdatesLockedRowCounterAndInsertsGuideWithSameAdminContext() {
        ProtectionGuideVersionCounter counter = counter();
        when(counters.findByProtectionTypeForUpdate(ProtectionType.UTILITY_MODEL)).thenReturn(Optional.of(counter));
        when(guides.save(any(ProtectionGuide.class))).thenAnswer(call -> call.getArgument(0));
        Authentication auth = adminAuthentication();

        var created = service.create(new ProtectionGuideCreateRequest(ProtectionType.UTILITY_MODEL,
                DESCRIPTION, HTML), auth, ADMIN);

        assertEquals(2L, created.version());
        assertEquals(3L, counter.getNextVersion());
        assertEquals("BST:GUIDE_BOOTSTRAP", audit(counter, "insertionActor"));
        assertEquals("ADM:42", audit(counter, "updateActor"));
        assertEquals(NOW, audit(counter, "updateAt"));
        assertEquals("192.0.2.7", audit(counter, "updateHost"));
        var saved = org.mockito.ArgumentCaptor.forClass(ProtectionGuide.class);
        verify(guides).save(saved.capture());
        assertEquals("ADM:42", audit(saved.getValue(), "insertionActor"));
        assertEquals(NOW, saved.getValue().getCreatedAt());
        assertNull(audit(saved.getValue(), "updateActor"));
        verify(counters).findByProtectionTypeForUpdate(ProtectionType.UTILITY_MODEL);
        verify(counters, never()).save(any());
    }

    @Test
    void draftNoOpHasNoUpdateStampButChangedContentDoes() {
        ProtectionGuide draft = guide(ProtectionGuideStatus.DRAFT);
        when(guides.findByIdForUpdate(draft.getGuideId())).thenReturn(Optional.of(draft));
        Authentication auth = adminAuthentication();

        service.update(draft.getGuideId(), new ProtectionGuideUpdateRequest(DESCRIPTION, HTML), auth, ADMIN);
        assertNull(audit(draft, "updateActor"));
        assertNull(draft.getUpdatedAt());

        service.update(draft.getGuideId(), new ProtectionGuideUpdateRequest(DESCRIPTION,
                "<p>Contenido institucional modificado.</p>"), auth, ADMIN);
        assertEquals("ADM:42", audit(draft, "updateActor"));
        assertEquals(NOW, audit(draft, "updateAt"));
        assertEquals("192.0.2.7", audit(draft, "updateHost"));
        assertEquals(NOW, draft.getUpdatedAt());
        assertEquals("BST:GUIDE_BOOTSTRAP", audit(draft, "insertionActor"));
        verify(guides, never()).save(any());
    }

    @Test
    void activationStampsRetirementAndPromotionWithoutChangingInsertion() {
        ProtectionGuide target = guide(ProtectionGuideStatus.DRAFT);
        ProtectionGuide current = guide(ProtectionGuideStatus.ACTIVE);
        when(counters.findByProtectionTypeForUpdate(ProtectionType.UTILITY_MODEL))
                .thenReturn(Optional.of(counter()));
        when(guides.findById(target.getGuideId())).thenReturn(Optional.of(target));
        when(guides.findByIdForUpdate(target.getGuideId())).thenReturn(Optional.of(target));
        when(guides.findByProtectionTypeAndStatus(ProtectionType.UTILITY_MODEL, ProtectionGuideStatus.ACTIVE))
                .thenReturn(Optional.of(current));

        service.activate(target.getGuideId(), adminAuthentication(), ADMIN);

        assertEquals(ProtectionGuideStatus.RETIRED, current.getStatus());
        assertEquals(NOW, current.getRetiredAt());
        assertEquals(ProtectionGuideStatus.ACTIVE, target.getStatus());
        assertEquals(NOW, target.getActivatedAt());
        assertEquals(NOW, target.getLastVerifiedAt());
        for (ProtectionGuide guide : List.of(current, target)) {
            assertEquals("BST:GUIDE_BOOTSTRAP", audit(guide, "insertionActor"));
            assertEquals("ADM:42", audit(guide, "updateActor"));
            assertEquals(NOW, audit(guide, "updateAt"));
        }
        verify(guides).saveAndFlush(current);
        assertNull(audit(counters.findByProtectionTypeForUpdate(ProtectionType.UTILITY_MODEL)
                .orElseThrow(), "updateActor"));
    }

    @Test
    void unrelatedAdminContextCannotIncrementCounterOrCreateGuide() {
        Authentication auth = adminAuthentication();
        assertThrows(AuditContextException.class, () -> service.create(
                new ProtectionGuideCreateRequest(ProtectionType.UTILITY_MODEL, DESCRIPTION, HTML),
                auth, AuditContext.admin(43, "192.0.2.7")));
        verifyNoInteractions(counters, guides);
    }

    private Authentication adminAuthentication() {
        Authentication auth = mock(Authentication.class);
        User user = new User();
        user.setUserId(42L);
        user.setDoi("admin");
        user.setUserType("ADMIN");
        user.setStatus("A");
        when(auth.isAuthenticated()).thenReturn(true);
        when(auth.getAuthorities()).thenAnswer(call -> List.of(new SimpleGrantedAuthority("ROLE_ADMIN")));
        when(auth.getName()).thenReturn("admin");
        when(users.findByDoi("admin")).thenReturn(Optional.of(user));
        return auth;
    }

    private static ProtectionGuideVersionCounter counter() {
        ProtectionGuideVersionCounter counter = new ProtectionGuideVersionCounter();
        counter.setProtectionType(ProtectionType.UTILITY_MODEL);
        counter.setNextVersion(2L);
        counter.setInsertionAudit(new AuditStamp("BST:GUIDE_BOOTSTRAP", NOW.minusSeconds(3600), "worker-01"));
        return counter;
    }

    private static ProtectionGuide guide(ProtectionGuideStatus status) {
        ProtectionGuide guide = new ProtectionGuide();
        guide.setGuideId(UUID.randomUUID());
        guide.setProtectionType(ProtectionType.UTILITY_MODEL);
        guide.setVersion(status == ProtectionGuideStatus.ACTIVE ? 1L : 2L);
        guide.setStatus(status);
        guide.setShortDescription(DESCRIPTION);
        guide.setNextStepsContentHtml(HTML);
        guide.setInsertionAudit(new AuditStamp("BST:GUIDE_BOOTSTRAP", NOW.minusSeconds(3600), "worker-01"));
        return guide;
    }

    private static Object audit(Object target, String field) {
        return ReflectionTestUtils.getField(target, field);
    }
}
