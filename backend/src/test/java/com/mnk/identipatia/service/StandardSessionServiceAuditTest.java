package com.mnk.identipatia.service;

import com.mnk.identipatia.audit.AuditContext;
import com.mnk.identipatia.audit.AuditContextException;
import com.mnk.identipatia.audit.AuditValuesFactory;
import com.mnk.identipatia.audit.JpaAuditAdapter;
import com.mnk.identipatia.config.StandardSessionProperties;
import com.mnk.identipatia.dto.ConsentRequest;
import com.mnk.identipatia.dto.StandardSessionCreateRequest;
import com.mnk.identipatia.exception.StandardSessionRequiredException;
import com.mnk.identipatia.legal.service.TermsAcceptanceService;
import com.mnk.identipatia.legal.model.UserTermsAcceptance;
import com.mnk.identipatia.model.StandardSession;
import com.mnk.identipatia.model.StandardSessionCloseReason;
import com.mnk.identipatia.model.StandardSessionStatus;
import com.mnk.identipatia.model.User;
import com.mnk.identipatia.repository.StandardSessionRepository;
import com.mnk.identipatia.repository.UserRepository;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;
import org.mockito.ArgumentCaptor;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class StandardSessionServiceAuditTest {
    private static final Instant NOW = Instant.parse("2026-12-17T12:00:00Z");
    private static final String CLIENT_IP = "192.0.2.7";
    private final UserRepository users = mock(UserRepository.class);
    private final StandardSessionRepository sessions = mock(StandardSessionRepository.class);
    private final TermsAcceptanceService terms = mock(TermsAcceptanceService.class);
    private final StandardSessionTokenService tokens = mock(StandardSessionTokenService.class);
    private final StandardSessionResolver resolver = mock(StandardSessionResolver.class);
    private final StandardSessionProperties properties = properties();
    private final Clock clock = Clock.fixed(NOW, ZoneOffset.UTC);
    private final StandardSessionService service = new StandardSessionService(users, sessions, terms,
            tokens, resolver, properties, clock,
            new JpaAuditAdapter(new AuditValuesFactory(clock)));

    @Test
    void userCloseUsesVerifiedSessionOwnerAndPreservesInsertion() {
        StandardSession session = session();
        session.setCreatedAt(NOW.minusSeconds(3600));
        when(resolver.resolveAndRenew("token", CLIENT_IP))
                .thenReturn(Optional.of(new StandardSessionContext(session, session.getUser())));

        service.close("token", CLIENT_IP);

        assertEquals(StandardSessionStatus.CLOSED, session.getStatus());
        assertEquals(StandardSessionCloseReason.USER_REQUEST, session.getCloseReason());
        assertEquals(NOW, session.getClosedAt());
        assertEquals("STD:17", field(session, "updateActor"));
        assertEquals(CLIENT_IP, field(session, "updateHost"));
        assertEquals(NOW.minusSeconds(3600), session.getCreatedAt());
        verify(sessions).save(session);
    }

    @Test
    void invalidSessionCannotCloseOrStampAnUpdate() {
        when(resolver.resolveAndRenew("bad", CLIENT_IP)).thenReturn(Optional.empty());

        assertThrows(StandardSessionRequiredException.class, () -> service.close("bad", CLIENT_IP));

        verifyNoInteractions(sessions);
    }

    @Test
    void getAndConsentPropagateHttpOriginIntoValidatedResolver() {
        StandardSession session = session();
        var context = new StandardSessionContext(session, session.getUser());
        when(resolver.resolveAndRenew("token", CLIENT_IP)).thenReturn(Optional.of(context));
        when(resolver.resolveForConsent("token", CLIENT_IP)).thenReturn(Optional.of(context));

        assertEquals(StandardSessionStatus.ACTIVE, service.get("token", CLIENT_IP).status());
        ConsentRequest rejection = new ConsentRequest();
        rejection.setDecision("REJECTED");
        rejection.setContentHash("a".repeat(64));
        service.decideConsent("token", rejection, CLIENT_IP);

        verify(resolver).resolveAndRenew("token", CLIENT_IP);
        verify(resolver).resolveForConsent("token", CLIENT_IP);
        assertNull(field(session, "updateActor"));
        verifyNoInteractions(sessions);
        verify(terms, never()).acceptCurrent(any(), any(), any(), any());
    }

    @Test
    void affirmativeConsentUsesValidatedSessionIdentityAndHttpIp() {
        StandardSession session = session();
        var context = new StandardSessionContext(session, session.getUser());
        when(resolver.resolveForConsent("token", CLIENT_IP)).thenReturn(Optional.of(context));
        var acceptance = new UserTermsAcceptance();
        acceptance.setAcceptedAt(NOW);
        when(terms.acceptCurrent(17L, "a".repeat(64), TermsAcceptanceService.STANDARD_WEB,
                AuditContext.standard(17L, CLIENT_IP))).thenReturn(acceptance);
        ConsentRequest request = new ConsentRequest();
        request.setDecision("ACCEPTED");
        request.setContentHash("a".repeat(64));

        service.decideConsent("token", request, CLIENT_IP);

        verify(terms).acceptCurrent(17L, "a".repeat(64), TermsAcceptanceService.STANDARD_WEB,
                AuditContext.standard(17L, CLIENT_IP));
        verifyNoInteractions(sessions);
    }

    @Test
    void initialSessionInsertUsesPreauthenticationActorAndKeepsUserIdOnlyAsRelation() {
        StandardSessionCreateRequest request = request();
        User user = user(17L);
        when(users.findByDoi("document")).thenReturn(Optional.of(user));
        when(resolver.resolveValidForRotation(null)).thenReturn(Optional.empty());
        when(tokens.generateToken()).thenReturn("new-token");
        when(tokens.hash("new-token")).thenReturn(new byte[] { 1, 2, 3 });

        service.create(request, null, AuditContext.preauthenticationSessionCreate(CLIENT_IP));

        ArgumentCaptor<StandardSession> saved = ArgumentCaptor.forClass(StandardSession.class);
        verify(sessions).save(saved.capture());
        StandardSession session = saved.getValue();
        assertSame(user, session.getUser());
        assertEquals("PRE:SESSION_CREATE", field(session, "insertionActor"));
        assertEquals(CLIENT_IP, field(session, "insertionHost"));
        assertEquals(NOW, session.getCreatedAt());
        assertNull(field(session, "updateActor"));
        assertEquals(StandardSessionStatus.ACTIVE, session.getStatus());
        assertEquals(NOW.plus(properties.getInactivityTimeout()), session.getExpiresAt());
        assertEquals(NOW.plus(properties.getAbsoluteTimeout()), session.getAbsoluteExpiresAt());
    }

    @Test
    void creationUsesThePersistedAuditInstantForBothConfiguredTtls() {
        Clock advancing = mock(Clock.class);
        when(advancing.getZone()).thenReturn(ZoneOffset.UTC);
        when(advancing.instant()).thenReturn(NOW.plusNanos(789), NOW.plusNanos(345_789));
        var auditedService = new StandardSessionService(users, sessions, terms,
                tokens, resolver, properties, advancing, new JpaAuditAdapter(new AuditValuesFactory(advancing)));
        when(users.findByDoi("document")).thenReturn(Optional.of(user(17L)));
        when(resolver.resolveValidForRotation(null)).thenReturn(Optional.empty());
        when(tokens.generateToken()).thenReturn("new-token");
        when(tokens.hash("new-token")).thenReturn(new byte[] {1, 2, 3});

        auditedService.create(request(), null, AuditContext.preauthenticationSessionCreate(CLIENT_IP));

        ArgumentCaptor<StandardSession> saved = ArgumentCaptor.forClass(StandardSession.class);
        verify(sessions).save(saved.capture());
        var session = saved.getValue();
        assertEquals(properties.getInactivityTimeout(), Duration.between(session.getCreatedAt(), session.getExpiresAt()));
        assertEquals(properties.getAbsoluteTimeout(), Duration.between(session.getCreatedAt(), session.getAbsoluteExpiresAt()));
        assertEquals(NOW, session.getCreatedAt());
        assertEquals(session.getCreatedAt(), session.getLastActivityAt());
        verify(advancing, times(1)).instant();
    }

    @Test
    void rotationUsesVerifiedPreviousOwnerForCloseAndPreauthenticationForNewInsert() {
        User user = user(17L);
        StandardSession previous = session();
        previous.setUser(user(22L));
        previous.setCreatedAt(NOW.minusSeconds(3600));
        when(users.findByDoi("document")).thenReturn(Optional.of(user));
        when(resolver.resolveValidForRotation("old-token")).thenReturn(Optional.of(previous));
        when(tokens.generateToken()).thenReturn("new-token");
        when(tokens.hash("new-token")).thenReturn(new byte[] { 1, 2, 3 });

        service.create(request(), "old-token", AuditContext.preauthenticationSessionCreate(CLIENT_IP));

        ArgumentCaptor<StandardSession> saved = ArgumentCaptor.forClass(StandardSession.class);
        verify(sessions, times(2)).save(saved.capture());
        assertSame(previous, saved.getAllValues().get(0));
        assertEquals(StandardSessionStatus.CLOSED, previous.getStatus());
        assertEquals(StandardSessionCloseReason.ROTATED, previous.getCloseReason());
        assertEquals("STD:22", field(previous, "updateActor"));
        assertEquals(NOW.minusSeconds(3600), previous.getCreatedAt());
        assertEquals("PRE:SESSION_CREATE", field(saved.getAllValues().get(1), "insertionActor"));
    }

    @Test
    void sessionCreationRejectsHumanOrMissingContextBeforeAnySessionWrite() {
        when(users.findByDoi("document")).thenReturn(Optional.of(user(17L)));

        assertThrows(AuditContextException.class,
                () -> service.create(request(), null, AuditContext.standard(17, CLIENT_IP)));
        assertThrows(AuditContextException.class,
                () -> service.create(request(), null, null));

        verifyNoInteractions(sessions, resolver);
    }

    private static StandardSession session() {
        User user = user(17L);
        StandardSession session = new StandardSession();
        session.setUser(user);
        session.setStatus(StandardSessionStatus.ACTIVE);
        session.setExpiresAt(NOW.plusSeconds(1800));
        session.setAbsoluteExpiresAt(NOW.plusSeconds(86400));
        return session;
    }

    private static User user(long id) {
        User user = new User();
        user.setUserId(id);
        user.setDoiType("DNI");
        user.setUserType("STANDARD");
        user.setStatus("A");
        return user;
    }

    private static StandardSessionCreateRequest request() {
        StandardSessionCreateRequest request = new StandardSessionCreateRequest();
        request.setDoi("document");
        request.setDoiType("DNI");
        return request;
    }

    private static StandardSessionProperties properties() {
        StandardSessionProperties properties = new StandardSessionProperties();
        properties.setInactivityTimeout(Duration.ofMinutes(30));
        properties.setAbsoluteTimeout(Duration.ofHours(24));
        return properties;
    }

    private static Object field(StandardSession session, String name) {
        return ReflectionTestUtils.getField(session, name);
    }
}
