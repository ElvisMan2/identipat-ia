package com.mnk.identipatia.analysis.service;

import com.mnk.identipatia.audit.HttpAuditContextFactory;
import com.mnk.identipatia.config.BearerTokenRequest;
import com.mnk.identipatia.exception.ApiException;
import com.mnk.identipatia.exception.StandardSessionRequiredException;
import com.mnk.identipatia.model.User;
import com.mnk.identipatia.repository.UserRepository;
import com.mnk.identipatia.service.StandardSessionContext;
import com.mnk.identipatia.service.StandardSessionCookieService;
import com.mnk.identipatia.service.StandardSessionResolver;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Service;

import java.util.Collections;

@Service
public class AnalysisAccessResolver {
    private static final String ADMIN = "ADMIN";
    private static final String ACTIVE = "A";

    private final UserRepository userRepository;
    private final StandardSessionResolver sessionResolver;
    private final StandardSessionCookieService cookieService;
    private final HttpAuditContextFactory auditContexts;

    public AnalysisAccessResolver(UserRepository userRepository,
            StandardSessionResolver sessionResolver,
            StandardSessionCookieService cookieService,
            HttpAuditContextFactory auditContexts) {
        this.userRepository = userRepository;
        this.sessionResolver = sessionResolver;
        this.cookieService = cookieService;
        this.auditContexts = auditContexts;
    }

    public AnalysisAccessContext resolve(HttpServletRequest request, Authentication authentication) {
        if (BearerTokenRequest.isPresent(request)) {
            return resolveAdmin(request, authentication);
        }

        String clientIp = auditContexts.clientIp(request.getRemoteAddr(),
                Collections.list(request.getHeaders("X-Forwarded-For")));
        StandardSessionContext context = sessionResolver.resolveAndRenew(cookieService.readToken(request), clientIp)
                .orElseThrow(StandardSessionRequiredException::new);
        return AnalysisAccessContext.standard(context.user(), context.session(),
                auditContexts.standard(context.user().getUserId(), clientIp, java.util.List.of()));
    }

    private AnalysisAccessContext resolveAdmin(HttpServletRequest request, Authentication authentication) {
        if (authentication == null || !authentication.isAuthenticated()
                || authentication.getAuthorities().stream()
                        .noneMatch(authority -> "ROLE_ADMIN".equals(authority.getAuthority()))) {
            throw adminAuthenticationRequired();
        }

        User user = userRepository.findByDoi(authentication.getName())
                .orElseThrow(AnalysisAccessResolver::adminAuthenticationRequired);
        if (!ADMIN.equalsIgnoreCase(user.getUserType()) || !ACTIVE.equalsIgnoreCase(user.getStatus())) {
            throw adminAuthenticationRequired();
        }
        return AnalysisAccessContext.admin(user, auditContexts.admin(user.getUserId(),
                request.getRemoteAddr(), Collections.list(request.getHeaders("X-Forwarded-For"))));
    }

    private static ApiException adminAuthenticationRequired() {
        return new ApiException(HttpStatus.UNAUTHORIZED, "ADMIN_AUTHENTICATION_REQUIRED",
                "A valid active ADMIN Bearer token is required");
    }
}
