package com.mnk.identipatia.service;

import com.mnk.identipatia.audit.AuditContext;
import com.mnk.identipatia.audit.JpaAuditAdapter;
import com.mnk.identipatia.audit.TechnicalActor;
import com.mnk.identipatia.audit.TechnicalIdentityProvider;
import com.mnk.identipatia.config.StandardSessionProperties;
import com.mnk.identipatia.model.StandardSession;
import com.mnk.identipatia.model.StandardSessionCloseReason;
import com.mnk.identipatia.model.StandardSessionStatus;
import com.mnk.identipatia.repository.StandardSessionRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.annotation.Propagation;

import java.time.Clock;
import java.time.Instant;
import java.util.Optional;

@Service
public class StandardSessionResolver {
    private final StandardSessionRepository sessionRepository;
    private final StandardSessionTokenService tokenService;
    private final StandardSessionProperties properties;
    private final Clock clock;
    private final JpaAuditAdapter auditAdapter;
    private final TechnicalIdentityProvider technicalIdentity;

    public StandardSessionResolver(StandardSessionRepository sessionRepository,
            StandardSessionTokenService tokenService,
            StandardSessionProperties properties,
            Clock clock,
            JpaAuditAdapter auditAdapter,
            TechnicalIdentityProvider technicalIdentity) {
        this.sessionRepository = sessionRepository;
        this.tokenService = tokenService;
        this.properties = properties;
        this.clock = clock;
        this.auditAdapter = auditAdapter;
        this.technicalIdentity = technicalIdentity;
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public Optional<StandardSessionContext> resolveAndRenew(String rawToken, String verifiedClientIp) {
        Optional<StandardSession> active = resolveActive(rawToken);
        if (active.isEmpty()) {
            return Optional.empty();
        }
        StandardSession session = active.get();
        AuditContext context = AuditContext.standard(session.getUser().getUserId(), verifiedClientIp);
        Instant now = clock.instant();
        Instant renewed = now.plus(properties.getInactivityTimeout());
        Instant expiresAt = renewed.isBefore(session.getAbsoluteExpiresAt())
                ? renewed : session.getAbsoluteExpiresAt();
        if (!now.equals(session.getLastActivityAt()) || !expiresAt.equals(session.getExpiresAt())) {
            auditAdapter.update(session, context);
            session.setLastActivityAt(now);
            session.setExpiresAt(expiresAt);
        }
        return Optional.of(new StandardSessionContext(session, session.getUser()));
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public Optional<StandardSession> resolveValidForRotation(String rawToken) {
        return resolveActive(rawToken);
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public Optional<StandardSessionContext> resolveForConsent(String rawToken, String verifiedClientIp) {
        Optional<StandardSession> found = findByToken(rawToken);
        if (found.isPresent()
                && found.get().getStatus() == StandardSessionStatus.CLOSED
                && found.get().getCloseReason() == StandardSessionCloseReason.CONSENT_REJECTED
                && "STANDARD".equalsIgnoreCase(found.get().getUser().getUserType())
                && "A".equalsIgnoreCase(found.get().getUser().getStatus())) {
            return Optional.of(new StandardSessionContext(found.get(), found.get().getUser()));
        }
        return resolveAndRenew(rawToken, verifiedClientIp);
    }

    private Optional<StandardSession> resolveActive(String rawToken) {
        Optional<StandardSession> found = findByToken(rawToken);
        if (found.isEmpty()) {
            return Optional.empty();
        }
        StandardSession session = found.get();
        Instant now = clock.instant();
        if (!"STANDARD".equalsIgnoreCase(session.getUser().getUserType())) {
            return Optional.empty();
        }
        if (session.getStatus() != StandardSessionStatus.ACTIVE) {
            return Optional.empty();
        }
        if (!now.isBefore(session.getExpiresAt()) || !now.isBefore(session.getAbsoluteExpiresAt())) {
            auditAdapter.update(session,
                    AuditContext.process(TechnicalActor.SESSION_EXPIRATION, technicalIdentity));
            session.setStatus(StandardSessionStatus.EXPIRED);
            return Optional.empty();
        }
        if (!"A".equalsIgnoreCase(session.getUser().getStatus())) {
            auditAdapter.update(session,
                    AuditContext.process(TechnicalActor.SESSION_USER_INACTIVE, technicalIdentity));
            session.setStatus(StandardSessionStatus.CLOSED);
            session.setClosedAt(now);
            session.setCloseReason(StandardSessionCloseReason.USER_INACTIVE);
            return Optional.empty();
        }
        return Optional.of(session);
    }

    private Optional<StandardSession> findByToken(String rawToken) {
        if (rawToken == null || rawToken.isBlank()) {
            return Optional.empty();
        }
        return sessionRepository.findByTokenHash(tokenService.hash(rawToken));
    }
}
