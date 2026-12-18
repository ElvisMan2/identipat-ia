package com.mnk.identipatia.controller;

import com.mnk.identipatia.audit.AuditContext;
import com.mnk.identipatia.audit.HttpAuditContextFactory;
import com.mnk.identipatia.exception.ApiException;
import com.mnk.identipatia.model.User;
import com.mnk.identipatia.repository.UserRepository;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Component;

import java.util.Collections;

/** Resolves request IP and the persisted identity behind the verified ADMIN principal. */
@Component
public final class UserAuditContextResolver {
    private final UserRepository userRepository;
    private final HttpAuditContextFactory contexts;

    public UserAuditContextResolver(UserRepository userRepository, HttpAuditContextFactory contexts) {
        this.userRepository = userRepository;
        this.contexts = contexts;
    }

    public AuditContext registration(HttpServletRequest request) {
        return contexts.registration(request.getRemoteAddr(),
                Collections.list(request.getHeaders("X-Forwarded-For")));
    }

    public AuditContext admin(HttpServletRequest request, Authentication authentication) {
        if (authentication == null || !authentication.isAuthenticated()
                || authentication.getAuthorities().stream()
                        .noneMatch(authority -> "ROLE_ADMIN".equals(authority.getAuthority()))) {
            throw adminAuthenticationRequired();
        }
        User actor = userRepository.findByDoi(authentication.getName())
                .filter(user -> "ADMIN".equalsIgnoreCase(user.getUserType()))
                .filter(user -> "A".equalsIgnoreCase(user.getStatus()))
                .filter(user -> user.getUserId() != null && user.getUserId() > 0)
                .orElseThrow(UserAuditContextResolver::adminAuthenticationRequired);
        return contexts.admin(actor.getUserId(), request.getRemoteAddr(),
                Collections.list(request.getHeaders("X-Forwarded-For")));
    }

    private static ApiException adminAuthenticationRequired() {
        return new ApiException(HttpStatus.UNAUTHORIZED, "ADMIN_AUTHENTICATION_REQUIRED",
                "A valid active ADMIN Bearer token is required");
    }
}
