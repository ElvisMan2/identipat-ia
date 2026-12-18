package com.mnk.identipatia.controller;

import com.mnk.identipatia.audit.AuditContext;
import com.mnk.identipatia.audit.AuditContextException;
import com.mnk.identipatia.audit.ClientIpResolver;
import com.mnk.identipatia.audit.HttpAuditContextFactory;
import com.mnk.identipatia.dto.ConsentRequest;
import com.mnk.identipatia.dto.ConsentResponse;
import com.mnk.identipatia.dto.StandardSessionResponse;
import com.mnk.identipatia.dto.StandardSessionCreateRequest;
import com.mnk.identipatia.model.ConsentDecision;
import com.mnk.identipatia.model.StandardSessionStatus;
import com.mnk.identipatia.service.StandardSessionCookieService;
import com.mnk.identipatia.service.StandardSessionService;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class StandardSessionControllerAuditTest {
    private static final Instant NOW = Instant.parse("2026-12-17T12:00:00Z");
    private final StandardSessionService service = mock(StandardSessionService.class);
    private final StandardSessionCookieService cookies = mock(StandardSessionCookieService.class);
    private final StandardSessionController controller = new StandardSessionController(service, cookies,
            Clock.fixed(NOW, ZoneOffset.UTC), new HttpAuditContextFactory(new ClientIpResolver(List.of())));

    @Test
    void getUsesTransportPeerRatherThanUntrustedForwardedHeader() {
        MockHttpServletRequest request = request("192.0.2.7");
        request.addHeader("X-Forwarded-For", "198.51.100.9");
        when(cookies.readToken(request)).thenReturn("token");
        when(service.get("token", "192.0.2.7"))
                .thenReturn(new StandardSessionResponse(StandardSessionStatus.ACTIVE, NOW, NOW, false));

        assertEquals(StandardSessionStatus.ACTIVE, controller.get(request).status());

        verify(service).get("token", "192.0.2.7");
    }

    @Test
    void consentAndClosePropagateSameTrustedHttpOrigin() {
        MockHttpServletRequest request = request("192.0.2.7");
        MockHttpServletResponse response = new MockHttpServletResponse();
        when(cookies.readToken(request)).thenReturn("token");
        ConsentRequest consent = new ConsentRequest();
        consent.setDecision("REJECTED");
        consent.setContentHash("a".repeat(64));
        ConsentResponse consentResponse = new ConsentResponse(consent.getContentHash(),
                ConsentDecision.REJECTED, null, StandardSessionStatus.ACTIVE, true);
        when(service.decideConsent("token", consent, "192.0.2.7"))
                .thenReturn(new StandardSessionService.ConsentResult(consentResponse, false));

        assertSame(consentResponse, controller.consent(consent, request, response));
        assertEquals(204, controller.close(request, response).getStatusCode().value());

        verify(service).decideConsent("token", consent, "192.0.2.7");
        verify(service).close("token", "192.0.2.7");
    }

    @Test
    void invalidTransportPeerFailsBeforeCallingService() {
        assertThrows(AuditContextException.class, () -> controller.get(request("host.example")));
        verifyNoInteractions(service);
    }

    @Test
    void creationPassesFixedPreauthenticationContextFromTransportPeer() {
        MockHttpServletRequest request = request("192.0.2.7");
        request.addHeader("X-Forwarded-For", "198.51.100.9");
        MockHttpServletResponse response = new MockHttpServletResponse();
        StandardSessionCreateRequest body = new StandardSessionCreateRequest();
        body.setDoi("document");
        body.setDoiType("DNI");
        when(cookies.readToken(request)).thenReturn(null);
        when(service.create(eq(body), isNull(), eq(AuditContext.preauthenticationSessionCreate("192.0.2.7"))))
                .thenReturn(new StandardSessionService.CreatedSession("new-token",
                        new StandardSessionResponse(StandardSessionStatus.ACTIVE, NOW, NOW.plusSeconds(86400), true),
                        false));

        assertEquals(201, controller.create(body, request, response).getStatusCode().value());

        verify(service).create(body, null, AuditContext.preauthenticationSessionCreate("192.0.2.7"));
        verify(cookies).write(response, "new-token", NOW.plusSeconds(86400), NOW);
    }

    private static MockHttpServletRequest request(String peer) {
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.setRemoteAddr(peer);
        return request;
    }
}
