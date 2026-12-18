package com.mnk.identipatia.service;

import com.mnk.identipatia.audit.AuditContextException;
import com.mnk.identipatia.audit.AuditValuesFactory;
import com.mnk.identipatia.audit.JpaAuditAdapter;
import com.mnk.identipatia.audit.TechnicalIdentityProvider;
import com.mnk.identipatia.config.StandardSessionProperties;
import com.mnk.identipatia.model.StandardSession;
import com.mnk.identipatia.model.StandardSessionCloseReason;
import com.mnk.identipatia.model.StandardSessionStatus;
import com.mnk.identipatia.model.User;
import com.mnk.identipatia.repository.StandardSessionRepository;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class StandardSessionResolverAuditTest {
    private static final Instant NOW = Instant.parse("2026-12-17T12:00:00Z");
    private static final byte[] TOKEN_HASH = { 1, 2, 3 };
    private final StandardSessionRepository sessions = mock(StandardSessionRepository.class);
    private final StandardSessionTokenService tokens = mock(StandardSessionTokenService.class);
    private final StandardSessionProperties properties = properties();

    @Test
    void verifiedActiveSessionRenewsWithStandardActorAndKeepsInsertionFields() {
        StandardSession session = session(NOW.plusSeconds(600));
        session.setCreatedAt(NOW.minusSeconds(3600));
        found(session);

        assertTrue(resolver("worker-01.internal").resolveAndRenew("token", "192.0.2.7").isPresent());

        assertEquals(NOW, session.getLastActivityAt());
        assertEquals(NOW.plus(properties.getInactivityTimeout()), session.getExpiresAt());
        assertEquals(NOW.minusSeconds(3600), session.getCreatedAt());
        assertEquals("STD:17", field(session, "updateActor"));
        assertEquals("192.0.2.7", field(session, "updateHost"));
        assertEquals(NOW, field(session, "updateAt"));
    }

    @Test
    void renewalWithoutChangedValuesDoesNotStampUpdate() {
        StandardSession session = session(NOW.plus(properties.getInactivityTimeout()));
        session.setLastActivityAt(NOW);
        found(session);

        assertTrue(resolver("worker-01.internal").resolveAndRenew("token", "192.0.2.7").isPresent());

        assertNull(field(session, "updateActor"));
    }

    @Test
    void renewalNeverExtendsAbsoluteExpiry() {
        StandardSession session = session(NOW.plusSeconds(300));
        session.setAbsoluteExpiresAt(NOW.plusSeconds(900));
        found(session);

        assertTrue(resolver("worker-01.internal").resolveAndRenew("token", "192.0.2.7").isPresent());

        assertEquals(NOW.plusSeconds(900), session.getExpiresAt());
        assertEquals(NOW.plusSeconds(900), session.getAbsoluteExpiresAt());
        assertEquals("STD:17", field(session, "updateActor"));
    }

    @Test
    void temporalExpiryWritesOnlyWithTechnicalActorAndRealHostname() {
        StandardSession session = session(NOW);
        found(session);

        assertTrue(resolver("worker-01.internal").resolveAndRenew("token", "192.0.2.7").isEmpty());

        assertEquals(StandardSessionStatus.EXPIRED, session.getStatus());
        assertEquals("PRC:SESSION_EXPIRATION", field(session, "updateActor"));
        assertEquals("worker-01.internal", field(session, "updateHost"));
        assertNull(session.getClosedAt());
    }

    @Test
    void absoluteExpiryDuringRotationUsesTechnicalActorWithoutClosingAgain() {
        StandardSession session = session(NOW.plusSeconds(600));
        session.setAbsoluteExpiresAt(NOW);
        found(session);

        assertTrue(resolver("worker-01.internal").resolveValidForRotation("token").isEmpty());

        assertEquals(StandardSessionStatus.EXPIRED, session.getStatus());
        assertEquals("PRC:SESSION_EXPIRATION", field(session, "updateActor"));
        assertNull(session.getCloseReason());
    }

    @Test
    void alreadyClosedConsentSessionIsReadWithoutAuditUpdate() {
        StandardSession session = session(NOW.plusSeconds(600));
        session.setStatus(StandardSessionStatus.CLOSED);
        session.setCloseReason(StandardSessionCloseReason.CONSENT_REJECTED);
        found(session);

        assertTrue(resolver("worker-01.internal").resolveForConsent("token", "192.0.2.7").isPresent());

        assertNull(field(session, "updateActor"));
        assertEquals(StandardSessionStatus.CLOSED, session.getStatus());
    }

    @Test
    void inactiveOwnerClosesAutomaticallyWithTechnicalActorAndFullUpdateTriplet() {
        StandardSession session = session(NOW.plusSeconds(600));
        session.getUser().setStatus("I");
        session.setCreatedAt(NOW.minusSeconds(3600));
        found(session);

        assertTrue(resolver("worker-01.internal").resolveAndRenew("token", "192.0.2.7").isEmpty());

        assertEquals(StandardSessionStatus.CLOSED, session.getStatus());
        assertEquals(StandardSessionCloseReason.USER_INACTIVE, session.getCloseReason());
        assertEquals(NOW, session.getClosedAt());
        assertEquals("PRC:SESSION_USER_INACTIVE", field(session, "updateActor"));
        assertEquals("worker-01.internal", field(session, "updateHost"));
        assertEquals(NOW, field(session, "updateAt"));
        assertEquals(NOW.minusSeconds(3600), session.getCreatedAt());
    }

    @Test
    void alreadyClosedInactiveOwnerDoesNotReceiveAnotherAuditUpdate() {
        StandardSession session = session(NOW.plusSeconds(600));
        session.getUser().setStatus("I");
        session.setStatus(StandardSessionStatus.CLOSED);
        session.setCloseReason(StandardSessionCloseReason.USER_INACTIVE);
        found(session);

        assertTrue(resolver("worker-01.internal").resolveAndRenew("token", "192.0.2.7").isEmpty());

        assertNull(field(session, "updateActor"));
    }

    @Test
    void inactiveOwnerWithoutRealHostnameFailsBeforeAutomaticClose() {
        StandardSession session = session(NOW.plusSeconds(600));
        session.getUser().setStatus("I");
        found(session);

        assertThrows(AuditContextException.class,
                () -> resolver(null).resolveAndRenew("token", "192.0.2.7"));

        assertEquals(StandardSessionStatus.ACTIVE, session.getStatus());
        assertNull(field(session, "updateActor"));
    }

    @Test
    void expiryWithoutValidHostnameFailsBeforeChangingSession() {
        StandardSession session = session(NOW);
        found(session);

        assertThrows(AuditContextException.class,
                () -> resolver(null).resolveValidForRotation("token"));

        assertEquals(StandardSessionStatus.ACTIVE, session.getStatus());
        assertNull(field(session, "updateActor"));
    }

    @Test
    void invalidTokenAndInvalidClientIpNeverStampHumanActivity() {
        assertTrue(resolver("worker-01.internal").resolveAndRenew(null, "192.0.2.7").isEmpty());
        verifyNoInteractions(sessions);

        StandardSession session = session(NOW.plusSeconds(600));
        found(session);
        assertThrows(AuditContextException.class,
                () -> resolver("worker-01.internal").resolveAndRenew("token", "bad-host"));
        assertNull(field(session, "updateActor"));
        assertEquals(NOW.minusSeconds(60), session.getLastActivityAt());
    }

    private StandardSessionResolver resolver(String hostname) {
        Clock clock = Clock.fixed(NOW, ZoneOffset.UTC);
        return new StandardSessionResolver(sessions, tokens, properties, clock,
                new JpaAuditAdapter(new AuditValuesFactory(clock)),
                new TechnicalIdentityProvider(() -> hostname));
    }

    private void found(StandardSession session) {
        when(tokens.hash("token")).thenReturn(TOKEN_HASH);
        when(sessions.findByTokenHash(TOKEN_HASH)).thenReturn(Optional.of(session));
    }

    private static StandardSession session(Instant expiresAt) {
        User user = new User();
        user.setUserId(17L);
        user.setUserType("STANDARD");
        user.setStatus("A");
        StandardSession session = new StandardSession();
        session.setUser(user);
        session.setStatus(StandardSessionStatus.ACTIVE);
        session.setLastActivityAt(NOW.minusSeconds(60));
        session.setExpiresAt(expiresAt);
        session.setAbsoluteExpiresAt(NOW.plus(Duration.ofHours(24)));
        return session;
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
