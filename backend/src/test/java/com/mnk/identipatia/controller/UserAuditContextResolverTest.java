package com.mnk.identipatia.controller;

import com.mnk.identipatia.audit.AuditContext;
import com.mnk.identipatia.audit.AuditContextException;
import com.mnk.identipatia.audit.ClientIpResolver;
import com.mnk.identipatia.audit.HttpAuditContextFactory;
import com.mnk.identipatia.exception.ApiException;
import com.mnk.identipatia.model.User;
import com.mnk.identipatia.repository.UserRepository;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.authority.SimpleGrantedAuthority;

import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class UserAuditContextResolverTest {
    private final UserRepository users = mock(UserRepository.class);
    private final UserAuditContextResolver resolver = new UserAuditContextResolver(users,
            new HttpAuditContextFactory(new ClientIpResolver(List.of())));

    @Test
    void registrationUsesTransportPeerAndNeverTheForwardedHeaderOrBodyIdentity() {
        MockHttpServletRequest request = request("192.0.2.7");
        request.addHeader("X-Forwarded-For", "198.51.100.9");

        assertEquals(AuditContext.registration("192.0.2.7"), resolver.registration(request));
        verifyNoInteractions(users);
    }

    @Test
    void adminUsesPersistedActivePrincipalIdEvenWhenTargetDiffers() {
        User admin = admin(42L, "ADMIN", "A");
        when(users.findByDoi("verified-doi")).thenReturn(Optional.of(admin));
        MockHttpServletRequest request = request("192.0.2.7");
        request.addHeader("X-Forwarded-For", "198.51.100.9");

        assertEquals(AuditContext.admin(42, "192.0.2.7"), resolver.admin(request, principal()));
        verify(users).findByDoi("verified-doi");
    }

    @Test
    void adminFailsClosedForMissingOrUnverifiedIdentityAndInvalidIp() {
        MockHttpServletRequest request = request("192.0.2.7");
        assertThrows(ApiException.class, () -> resolver.admin(request, null));
        Authentication standard = new UsernamePasswordAuthenticationToken("verified-doi", null,
                List.of(new SimpleGrantedAuthority("ROLE_STANDARD")));
        assertThrows(ApiException.class, () -> resolver.admin(request, standard));
        verifyNoInteractions(users);

        for (User invalid : List.of(admin(null, "ADMIN", "A"), admin(42L, "STANDARD", "A"),
                admin(42L, "ADMIN", "I"))) {
            when(users.findByDoi("verified-doi")).thenReturn(Optional.of(invalid));
            assertThrows(ApiException.class, () -> resolver.admin(request, principal()));
        }
        when(users.findByDoi("verified-doi")).thenReturn(Optional.of(admin(42L, "ADMIN", "A")));
        assertThrows(AuditContextException.class, () -> resolver.admin(request("bad-host"), principal()));
    }

    private static MockHttpServletRequest request(String peer) {
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.setRemoteAddr(peer);
        return request;
    }

    private static Authentication principal() {
        return new UsernamePasswordAuthenticationToken("verified-doi", null,
                List.of(new SimpleGrantedAuthority("ROLE_ADMIN")));
    }

    private static User admin(Long id, String type, String status) {
        User user = new User();
        user.setUserId(id);
        user.setUserType(type);
        user.setStatus(status);
        return user;
    }
}
