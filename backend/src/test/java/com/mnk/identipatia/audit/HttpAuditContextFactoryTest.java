package com.mnk.identipatia.audit;

import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class HttpAuditContextFactoryTest {
    private static final String CLIENT_IP = "192.0.2.7";

    @Test
    void registrationHasOnlyTheFixedActorAndCanStampInitialInsert() {
        var context = AuditContext.registration(CLIENT_IP);
        assertEquals(AuditOrigin.REGISTRATION, context.origin());
        assertEquals("REG:STANDARD", context.actor());
        assertEquals(CLIENT_IP, context.host());

        var values = new AuditValuesFactory(Clock.fixed(Instant.parse("2026-12-17T10:00:00Z"), ZoneOffset.UTC));
        var insertion = new JdbcAuditAdapter(values).insertion(context);
        assertEquals("REG:STANDARD", insertion.get("VC_USR_INS"));
        assertEquals(CLIENT_IP, insertion.get("VC_HOST_INS"));
        assertNull(insertion.get("VC_USR_UPD"));
        assertThrows(AuditContextException.class, () -> values.update(context));
        assertThrows(AuditContextException.class, () -> new JdbcAuditAdapter(values).update(context));
    }

    @Test
    void registrationRejectsArbitraryActorsAndInvalidHttpIps() {
        for (String actor : List.of("REG:ADMIN", "REG:STANDARD:0", "REG:0", "REG:STANDARD ", "STD:1")) {
            assertThrows(AuditContextException.class,
                    () -> new AuditContext(AuditOrigin.REGISTRATION, actor, CLIENT_IP));
        }
        for (String ip : List.of("", "0.0.0.0", "224.0.0.1", "example.com", "192.0.2.7\nsecret")) {
            assertThrows(AuditContextException.class, () -> AuditContext.registration(ip));
        }
        assertThrows(AuditContextException.class,
                () -> new AuditContext(AuditOrigin.REGISTRATION, "REG:STANDARD", "2001:db8::7"));
        assertEquals(ClientIpResolver.canonicalIp("2001:db8::7"),
                AuditContext.registration("2001:db8::7").host());
        assertFalse(assertThrows(AuditContextException.class,
                () -> AuditContext.registration("192.0.2.7\nsecret")).getMessage().contains("secret"));
    }

    @Test
    void registrationTermsIsFixedToTrustedHttpIpAndInsertOnly() {
        var factory = new HttpAuditContextFactory(new ClientIpResolver(List.of()));
        var values = new AuditValuesFactory(Clock.fixed(Instant.parse("2026-12-17T10:00:00Z"), ZoneOffset.UTC));
        AuditContext context = factory.registrationTerms(CLIENT_IP, List.of("198.51.100.9"));
        assertEquals(AuditOrigin.REGISTRATION, context.origin());
        assertEquals("REG:TERMS", context.actor());
        assertEquals(CLIENT_IP, context.host());
        assertEquals("REG:TERMS", values.insertion(context).actor());
        assertThrows(AuditContextException.class, () -> values.update(context));
        assertThrows(AuditContextException.class, () -> factory.registrationTerms("unknown", List.of()));
        assertThrows(AuditContextException.class,
                () -> new AuditContext(AuditOrigin.REGISTRATION, "REG:TERMS:17", CLIENT_IP));
    }

    @Test
    void requestFactoryUsesPeerForUntrustedConnectionsAndVerifiedIdsForExistingActors() {
        var factory = new HttpAuditContextFactory(new ClientIpResolver(List.of()));
        var headers = List.of("198.51.100.9");
        assertEquals(new AuditContext(AuditOrigin.REGISTRATION, "REG:STANDARD", CLIENT_IP),
                factory.registration(CLIENT_IP, headers));
        assertEquals(new AuditContext(AuditOrigin.ADMIN, "ADM:42", CLIENT_IP),
                factory.admin(42, CLIENT_IP, headers));
        assertEquals(new AuditContext(AuditOrigin.STANDARD, "STD:17", CLIENT_IP),
                factory.standard(17, CLIENT_IP, headers));
        assertThrows(AuditContextException.class, () -> factory.admin(0, CLIENT_IP, headers));
        assertThrows(AuditContextException.class, () -> factory.standard(0, CLIENT_IP, headers));
        assertThrows(AuditContextException.class, () -> factory.registration("unknown", headers));
        assertThrows(AuditContextException.class, () -> new HttpAuditContextFactory(null));
    }

    @Test
    void requestFactoryHonorsTrustedProxyChainAndFailsClosedWhenAmbiguous() {
        var factory = new HttpAuditContextFactory(new ClientIpResolver(List.of("10.0.0.0/8")));
        assertEquals("198.51.100.9", factory.registration("10.0.0.2",
                List.of("203.0.113.5, 198.51.100.9, 10.0.0.1")).host());
        assertThrows(AuditContextException.class, () -> factory.registration("10.0.0.2", List.of()));
        assertThrows(AuditContextException.class,
                () -> factory.standard(17, "10.0.0.2", List.of("192.0.2.1", "192.0.2.2")));
        assertThrows(AuditContextException.class,
                () -> factory.admin(42, "10.0.0.2", List.of("10.0.0.1")));
    }

    @Test
    void technicalActorsKeepTheirExistingHostnameAndCatalogRules() {
        var provider = new TechnicalIdentityProvider(() -> "worker-01.internal");
        assertEquals("PRC:ANALYSIS_WORKER", AuditContext.process(TechnicalActor.ANALYSIS_WORKER, provider).actor());
        assertEquals("BST:MIGRATION", AuditContext.bootstrap(TechnicalActor.MIGRATION, provider).actor());
        assertThrows(AuditContextException.class,
                () -> AuditContext.process(TechnicalActor.MIGRATION, provider));
        assertThrows(AuditContextException.class,
                () -> AuditContext.bootstrap(TechnicalActor.ANALYSIS_WORKER, provider));
    }

    @Test
    void preauthenticationSessionCreationHasFixedInsertOnlyActorAndHttpIp() {
        var factory = new HttpAuditContextFactory(new ClientIpResolver(List.of()));
        AuditContext context = factory.sessionCreation("192.0.2.7", List.of("198.51.100.9"));
        var values = new AuditValuesFactory(Clock.fixed(Instant.parse("2026-12-17T10:00:00Z"), ZoneOffset.UTC));

        assertEquals(AuditOrigin.PREAUTHENTICATION, context.origin());
        assertEquals("PRE:SESSION_CREATE", context.actor());
        assertEquals("192.0.2.7", context.host());
        assertEquals("PRE:SESSION_CREATE", values.insertion(context).actor());
        assertThrows(AuditContextException.class, () -> values.update(context));
        assertThrows(AuditContextException.class, () -> new JdbcAuditAdapter(values).update(context));
    }

    @Test
    void preauthenticationRejectsOtherActorsAndInvalidIps() {
        for (String actor : List.of("PRE:STANDARD", "PRE:SESSION_CLOSE", "PRE:SESSION_CREATE:1", "PRE:SESSION_CREATE ")) {
            assertThrows(AuditContextException.class,
                    () -> new AuditContext(AuditOrigin.PREAUTHENTICATION, actor, "192.0.2.7"));
        }
        assertThrows(AuditContextException.class,
                () -> AuditContext.preauthenticationSessionCreate("bad-host"));
        assertThrows(AuditContextException.class,
                () -> new HttpAuditContextFactory(new ClientIpResolver(List.of("10.0.0.0/8")))
                        .sessionCreation("10.0.0.2", List.of()));
    }
}
