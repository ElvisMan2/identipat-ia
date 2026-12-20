package com.mnk.identipatia.service;

import com.mnk.identipatia.audit.AuditContext;
import com.mnk.identipatia.audit.AuditContextException;
import com.mnk.identipatia.audit.AuditOrigin;
import com.mnk.identipatia.audit.JpaAuditAdapter;
import com.mnk.identipatia.config.StandardSessionProperties;
import com.mnk.identipatia.dto.ConsentRequest;
import com.mnk.identipatia.dto.ConsentResponse;
import com.mnk.identipatia.dto.StandardSessionCreateRequest;
import com.mnk.identipatia.dto.StandardSessionResponse;
import com.mnk.identipatia.exception.ApiException;
import com.mnk.identipatia.exception.StandardSessionRequiredException;
import com.mnk.identipatia.legal.model.UserTermsAcceptance;
import com.mnk.identipatia.legal.service.TermsAcceptanceService;
import com.mnk.identipatia.model.ConsentDecision;
import com.mnk.identipatia.model.StandardSession;
import com.mnk.identipatia.model.StandardSessionCloseReason;
import com.mnk.identipatia.model.StandardSessionStatus;
import com.mnk.identipatia.model.User;
import com.mnk.identipatia.repository.StandardSessionRepository;
import com.mnk.identipatia.repository.UserRepository;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.Instant;
import java.util.Locale;
import java.util.Optional;
import java.util.UUID;

@Service
public class StandardSessionService {
    private static final String STANDARD = "STANDARD";
    private static final String ACTIVE = "A";

    private final UserRepository userRepository;
    private final StandardSessionRepository sessionRepository;
    private final TermsAcceptanceService termsAcceptanceService;
    private final StandardSessionTokenService tokenService;
    private final StandardSessionResolver resolver;
    private final StandardSessionProperties properties;
    private final Clock clock;
    private final JpaAuditAdapter auditAdapter;

    public StandardSessionService(UserRepository userRepository,
            StandardSessionRepository sessionRepository,
            TermsAcceptanceService termsAcceptanceService,
            StandardSessionTokenService tokenService,
            StandardSessionResolver resolver,
            StandardSessionProperties properties,
            Clock clock,
            JpaAuditAdapter auditAdapter) {
        this.userRepository = userRepository;
        this.sessionRepository = sessionRepository;
        this.termsAcceptanceService = termsAcceptanceService;
        this.tokenService = tokenService;
        this.resolver = resolver;
        this.properties = properties;
        this.clock = clock;
        this.auditAdapter = auditAdapter;
    }

    @Transactional
    public CreatedSession create(StandardSessionCreateRequest request, String presentedToken,
            AuditContext insertionContext) {
        validateDocumentType(request.getDoiType());
        User user = userRepository.findByDoi(request.getDoi())
                .orElseThrow(() -> new ApiException(HttpStatus.CONFLICT,
                        "STANDARD_REGISTRATION_REQUIRED", "A STANDARD registration is required"));
        if (!request.getDoiType().equalsIgnoreCase(user.getDoiType())) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "INVALID_DOCUMENT", "Document data is invalid");
        }
        if (!STANDARD.equalsIgnoreCase(user.getUserType())
                || !ACTIVE.equalsIgnoreCase(user.getStatus())) {
            throw new ApiException(HttpStatus.CONFLICT, "STANDARD_SESSION_NOT_AVAILABLE",
                "A session is not available for this user");
        }

        if (insertionContext == null || insertionContext.origin() != AuditOrigin.PREAUTHENTICATION) {
            throw new AuditContextException("Session creation audit context is required");
        }
        String verifiedClientIp = insertionContext.host();
        StandardSession session = new StandardSession();
        auditAdapter.insert(session, insertionContext);
        Instant now = session.getCreatedAt();
        Optional<StandardSession> previousSession = resolver.resolveValidForRotation(presentedToken);
        previousSession.ifPresent(previous -> {
            auditAdapter.update(previous,
                    AuditContext.standard(previous.getUser().getUserId(), verifiedClientIp));
            previous.setStatus(StandardSessionStatus.CLOSED);
            previous.setClosedAt(now);
            previous.setCloseReason(StandardSessionCloseReason.ROTATED);
            sessionRepository.save(previous);
        });

        String rawToken = tokenService.generateToken();
        Instant absoluteExpiresAt = now.plus(properties.getAbsoluteTimeout());
        Instant expiresAt = now.plus(properties.getInactivityTimeout());
        if (expiresAt.isAfter(absoluteExpiresAt)) {
            expiresAt = absoluteExpiresAt;
        }

        session.setSessionId(UUID.randomUUID());
        session.setUser(user);
        session.setTokenHash(tokenService.hash(rawToken));
        session.setStatus(StandardSessionStatus.ACTIVE);
        session.setLastActivityAt(now);
        session.setExpiresAt(expiresAt);
        session.setAbsoluteExpiresAt(absoluteExpiresAt);
        sessionRepository.save(session);

        return new CreatedSession(rawToken, sessionResponse(session), previousSession.isPresent());
    }

    @Transactional
    public StandardSessionResponse get(String rawToken, String verifiedClientIp) {
        return sessionResponse(requireSession(rawToken, verifiedClientIp).session());
    }

    @Transactional
    public ConsentResult decideConsent(String rawToken, ConsentRequest request, String verifiedClientIp) {
        StandardSessionContext context = resolver.resolveForConsent(rawToken, verifiedClientIp)
                .orElseThrow(StandardSessionRequiredException::new);
        ConsentDecision requestedDecision = parseDecision(request.getDecision());
        if (context.session().getStatus() != StandardSessionStatus.ACTIVE) {
            throw new StandardSessionRequiredException();
        }
        termsAcceptanceService.requireMatchingCurrent(request.getContentHash());
        UserTermsAcceptance acceptance = requestedDecision == ConsentDecision.ACCEPTED
                ? termsAcceptanceService.acceptCurrent(context.user().getUserId(), request.getContentHash(),
                        TermsAcceptanceService.STANDARD_WEB,
                        AuditContext.standard(context.user().getUserId(), verifiedClientIp))
                : null;
        ConsentResponse response = new ConsentResponse(request.getContentHash(), requestedDecision,
                acceptance == null ? null : acceptance.getAcceptedAt(), context.session().getStatus(),
                requestedDecision != ConsentDecision.ACCEPTED);
        return new ConsentResult(response, false);
    }

    @Transactional
    public void close(String rawToken, String verifiedClientIp) {
        StandardSession session = requireSession(rawToken, verifiedClientIp).session();
        auditAdapter.update(session, AuditContext.standard(session.getUser().getUserId(), verifiedClientIp));
        session.setStatus(StandardSessionStatus.CLOSED);
        session.setClosedAt(clock.instant());
        session.setCloseReason(StandardSessionCloseReason.USER_REQUEST);
        sessionRepository.save(session);
    }

    private StandardSessionContext requireSession(String rawToken, String verifiedClientIp) {
        return resolver.resolveAndRenew(rawToken, verifiedClientIp)
                .orElseThrow(StandardSessionRequiredException::new);
    }

    private StandardSessionResponse sessionResponse(StandardSession session) {
        boolean accepted = termsAcceptanceService.hasCurrentAcceptance(session.getUser().getUserId());
        return new StandardSessionResponse(session.getStatus(), session.getExpiresAt(),
                session.getAbsoluteExpiresAt(), !accepted);
    }

    private static ConsentDecision parseDecision(String value) {
        try {
            return ConsentDecision.valueOf(value.toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException ex) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "INVALID_CONSENT_DECISION",
                    "Consent decision must be ACCEPTED or REJECTED");
        }
    }

    private static void validateDocumentType(String doiType) {
        if (!"DNI".equalsIgnoreCase(doiType) && !"CE".equalsIgnoreCase(doiType)) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "INVALID_DOCUMENT", "Document data is invalid");
        }
    }

    public record CreatedSession(String rawToken, StandardSessionResponse response, boolean rotated) { }
    public record ConsentResult(ConsentResponse response, boolean clearCookie) { }
}
