package com.mnk.identipatia.analysis.service;

import com.mnk.identipatia.audit.ClientIpResolver;
import com.mnk.identipatia.audit.HttpAuditContextFactory;
import com.mnk.identipatia.model.StandardSession;
import com.mnk.identipatia.model.User;
import com.mnk.identipatia.repository.UserRepository;
import com.mnk.identipatia.service.StandardSessionContext;
import com.mnk.identipatia.service.StandardSessionCookieService;
import com.mnk.identipatia.service.StandardSessionResolver;
import jakarta.servlet.http.HttpServletRequest;
import org.junit.jupiter.api.Test;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;

import java.util.Collections;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

class AnalysisAccessAuditTest {
    private final UserRepository users = mock(UserRepository.class);
    private final StandardSessionResolver sessions = mock(StandardSessionResolver.class);
    private final StandardSessionCookieService cookies = mock(StandardSessionCookieService.class);
    private final AnalysisAccessResolver resolver = new AnalysisAccessResolver(users, sessions, cookies,
            new HttpAuditContextFactory(new ClientIpResolver(List.of())));

    @Test
    void adminActorComesFromVerifiedPrincipalAndTransportPeer() {
        HttpServletRequest request = request("Bearer test", "192.0.2.10");
        User admin = user(31, "ADMIN");
        admin.setDoi("12345678");
        when(users.findByDoi("12345678")).thenReturn(Optional.of(admin));
        var authentication = new UsernamePasswordAuthenticationToken("12345678", "",
                List.of(new SimpleGrantedAuthority("ROLE_ADMIN")));

        var access = resolver.resolve(request, authentication);
        assertThat(access.requireAuditContext().actor()).isEqualTo("ADM:31");
        assertThat(access.requireAuditContext().host()).isEqualTo("192.0.2.10");
        verifyNoInteractions(sessions, cookies);
    }

    @Test
    void standardUsesValidatedSessionOnceAndIgnoresUntrustedForwarding() {
        HttpServletRequest request = request(null, "198.51.100.20");
        when(cookies.readToken(request)).thenReturn("token");
        User standard = user(41, "STANDARD");
        StandardSession session = new StandardSession();
        session.setSessionId(UUID.randomUUID());
        when(sessions.resolveAndRenew("token", "198.51.100.20"))
                .thenReturn(Optional.of(new StandardSessionContext(session, standard)));

        var access = resolver.resolve(request, null);
        assertThat(access.requireAuditContext().actor()).isEqualTo("STD:41");
        assertThat(access.requireAuditContext().host()).isEqualTo("198.51.100.20");
        verify(sessions, times(1)).resolveAndRenew("token", "198.51.100.20");
        verifyNoInteractions(users);
    }

    private static HttpServletRequest request(String bearer, String remote) {
        HttpServletRequest request = mock(HttpServletRequest.class);
        when(request.getHeader("Authorization")).thenReturn(bearer);
        when(request.getRemoteAddr()).thenReturn(remote);
        when(request.getHeaders("X-Forwarded-For"))
                .thenReturn(Collections.enumeration(List.of("203.0.113.99")));
        return request;
    }

    private static User user(long id, String role) {
        User user = new User();
        user.setUserId(id);
        user.setUserType(role);
        user.setStatus("A");
        return user;
    }
}
