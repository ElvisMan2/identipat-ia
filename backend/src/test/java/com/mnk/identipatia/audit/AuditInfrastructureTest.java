package com.mnk.identipatia.audit;

import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Callable;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicReference;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;

class AuditInfrastructureTest {
    private static final Instant FIRST = Instant.parse("2026-12-16T10:00:00Z");

    @Test // B-T01
    void humanActorsUseVerifiedPositiveInternalIdsAndIp() {
        assertEquals("ADM:42", AuditContext.admin(42, "192.0.2.7").actor());
        assertEquals("STD:42", AuditContext.standard(42, "2001:db8::7").actor());
        assertEquals("192.0.2.7", AuditContext.admin(42, "192.0.2.7").host());
        assertNotEquals(AuditContext.admin(42, "192.0.2.7").actor(),
                AuditContext.standard(42, "192.0.2.7").actor());
    }

    @Test // B-T02
    void technicalActorsHaveExplicitOriginAndInjectedActualHostname() {
        var provider = new TechnicalIdentityProvider(() -> "worker-01.internal");
        assertEquals("PRC:ANALYSIS_WORKER", AuditContext.process(TechnicalActor.ANALYSIS_WORKER, provider).actor());
        assertEquals("BST:MIGRATION", AuditContext.bootstrap(TechnicalActor.MIGRATION, provider).actor());
        assertEquals("worker-01.internal", AuditContext.process(TechnicalActor.ANALYSIS_WORKER, provider).host());
        assertThrows(AuditContextException.class,
                () -> AuditContext.process(TechnicalActor.ADMIN_PROVISIONING, provider));
    }

    @Test // B-T03
    void fixedClockProducesCompleteInsertionAndAbsentUpdate() {
        var context = AuditContext.admin(7, "192.0.2.7");
        var stamp = new AuditValuesFactory(Clock.fixed(FIRST, ZoneOffset.UTC)).insertion(context);
        var params = new JdbcAuditAdapter(new AuditValuesFactory(Clock.fixed(FIRST, ZoneOffset.UTC)))
                .insertion(context);
        assertEquals(new AuditStamp("ADM:7", FIRST, "192.0.2.7"), stamp);
        assertNull(params.get("VC_USR_UPD"));
        assertNull(params.get("DT_FECHA_UPD"));
        assertNull(params.get("VC_HOST_UPD"));
    }

    @Test // B-T04
    void updateChangesOnlyUpdateTriplet() {
        var target = new MemoryTarget();
        var adapter = new JpaAuditAdapter(new AuditValuesFactory(Clock.fixed(FIRST, ZoneOffset.UTC)));
        adapter.insert(target, AuditContext.admin(7, "192.0.2.7"));
        AuditStamp original = target.insertion;
        adapter.update(target, AuditContext.standard(8, "2001:db8::8"));
        assertSame(original, target.insertion);
        assertEquals("STD:8", target.update.actor());
        assertEquals(FIRST, target.update.at());
    }

    @Test // B-T05
    void rejectsInvalidContextWithoutLeakingItsValue() {
        assertThrows(AuditContextException.class, () -> new AuditValuesFactory(Clock.systemUTC()).insertion(null));
        assertThrows(AuditContextException.class,
                () -> new AuditValuesFactory(Clock.fixed(FIRST, ZoneOffset.ofHours(-5))));
        assertThrows(AuditContextException.class, () -> AuditContext.admin(0, "192.0.2.1"));
        assertThrows(AuditContextException.class, () -> AuditContext.standard(-1, "192.0.2.1"));
        assertThrows(AuditContextException.class, () -> AuditContext.admin(1, ""));
        assertThrows(AuditContextException.class, () -> AuditContext.admin(1, "0.0.0.0"));
        assertThrows(AuditContextException.class, () -> AuditContext.admin(1, "192.0.2.1\nsecret"));
        assertThrows(AuditContextException.class,
                () -> new AuditContext(AuditOrigin.ADMIN, "ADM:123456789012345678901234567890123456", "192.0.2.1"));
        assertThrows(AuditContextException.class,
                () -> new AuditContext(AuditOrigin.PROCESS, "PRC:ARBITRARY", "worker-01"));
        assertThrows(AuditContextException.class,
                () -> new AuditContext(AuditOrigin.ADMIN, "ADM:1", "not-an-ip"));
        assertFalse(assertThrows(AuditContextException.class,
                () -> AuditContext.admin(1, "192.0.2.1\nsecret")).getMessage().contains("secret"));
    }

    @Test // B-T06
    void directIpv4AndIpv6IgnoreSpoofedForwardedHeader() {
        var resolver = new ClientIpResolver(List.of());
        assertEquals("192.0.2.10", resolver.resolve("192.0.2.10", List.of("1.1.1.1")));
        assertEquals(ClientIpResolver.canonicalIp("2001:db8::10"),
                resolver.resolve("2001:db8::10", List.of("1.1.1.1")));
    }

    @Test // B-T07
    void trustedChainStopsAtRightmostUntrustedHop() {
        var resolver = new ClientIpResolver(List.of("10.0.0.0/8", "2001:db8::/32"));
        assertEquals("198.51.100.9", resolver.resolve("10.0.0.2",
                List.of("203.0.113.66, 198.51.100.9, 10.0.0.1")));
        assertEquals("198.51.100.9", resolver.resolve("2001:db8::2",
                List.of("203.0.113.66, 198.51.100.9, 2001:db8::1")));
    }

    @Test // B-T08
    void trustedProxyRejectsMissingMalformedAmbiguousAndExcessiveChains() {
        var resolver = new ClientIpResolver(List.of("10.0.0.0/8"));
        assertThrows(AuditContextException.class, () -> resolver.resolve("10.0.0.1", List.of()));
        assertThrows(AuditContextException.class,
                () -> resolver.resolve("10.0.0.1", List.of("192.0.2.1", "192.0.2.2")));
        assertThrows(AuditContextException.class,
                () -> resolver.resolve("10.0.0.1", List.of("unknown, 10.0.0.2")));
        assertThrows(AuditContextException.class,
                () -> resolver.resolve("10.0.0.1", List.of("10.0.0.2")));
        assertThrows(AuditContextException.class,
                () -> resolver.resolve("10.0.0.1", List.of("198.51.100.1,")));
        assertThrows(AuditContextException.class,
                () -> resolver.resolve("10.0.0.1", List.of("1.1.1.1,".repeat(17))));
        assertThrows(AuditContextException.class,
                () -> resolver.resolve("10.0.0.1", List.of("1".repeat(1025))));
    }

    @Test // B-T09
    void missingInvalidOrOversizeHostnameFailsWithoutFallback() {
        for (String host : new String[] { "", "bad host", "bad..host", "localhost\n", "x".repeat(81) }) {
            assertThrows(AuditContextException.class,
                    () -> AuditContext.process(TechnicalActor.ANALYSIS_WORKER,
                            new TechnicalIdentityProvider(() -> host)));
        }
        assertThrows(AuditContextException.class,
                () -> AuditContext.process(TechnicalActor.ANALYSIS_WORKER,
                        new TechnicalIdentityProvider(() -> null)));
    }

    @Test // B-T10: explicit context has no ambient scope to leak or restore
    void concurrentAndReusedThreadsKeepExplicitContextsSeparate() throws Exception {
        var factory = new AuditValuesFactory(Clock.fixed(FIRST, ZoneOffset.UTC));
        try (var executor = Executors.newFixedThreadPool(2)) {
            List<Callable<String>> tasks = new ArrayList<>();
            for (int i = 1; i <= 40; i++) {
                long id = i;
                tasks.add(() -> factory.insertion(AuditContext.admin(id, "192.0.2.1")).actor());
            }
            List<Future<String>> results = executor.invokeAll(tasks);
            for (int i = 0; i < results.size(); i++) {
                assertEquals("ADM:" + (i + 1), results.get(i).get());
            }
        }
    }

    @Test // B-T11
    void jpaAndJdbcAdaptersShareTypedTripletsWithoutRewritingInsert() {
        var factory = new AuditValuesFactory(Clock.fixed(FIRST, ZoneOffset.UTC));
        var context = AuditContext.admin(7, "192.0.2.7");
        var target = new MemoryTarget();
        new JpaAuditAdapter(factory).insert(target, context);
        Map<String, Object> insert = new JdbcAuditAdapter(factory).insertion(context);
        assertEquals(target.insertion.actor(), insert.get("VC_USR_INS"));
        assertEquals(target.insertion.at(), insert.get("DT_FECHA_INS"));
        assertEquals(target.insertion.host(), insert.get("VC_HOST_INS"));
        assertNull(target.update);
        assertEquals(6, insert.size());
        var update = new JdbcAuditAdapter(factory).update(context);
        assertEquals(3, update.size());
        assertInstanceOf(Instant.class, update.get("DT_FECHA_UPD"));
        assertFalse(update.containsKey("VC_USR_INS"));
    }

    @Test // B-T12
    void consecutiveOperationsReadClockSeparately() {
        AtomicReference<Instant> now = new AtomicReference<>(FIRST);
        AtomicInteger reads = new AtomicInteger();
        Clock clock = new Clock() {
            @Override public java.time.ZoneId getZone() { return ZoneOffset.UTC; }
            @Override public Clock withZone(java.time.ZoneId zone) { return this; }
            @Override public Instant instant() { reads.incrementAndGet(); return now.get(); }
        };
        var factory = new AuditValuesFactory(clock);
        var context = AuditContext.standard(9, "192.0.2.9");
        assertEquals(FIRST, factory.insertion(context).at());
        now.set(FIRST.plusSeconds(10));
        assertEquals(FIRST.plusSeconds(10), factory.update(context).at());
        assertEquals(2, reads.get());
    }

    @Test // B-T13
    void unknownGeneratedUserCannotBecomeHumanActor() {
        assertThrows(AuditContextException.class, () -> AuditContext.standard(0, "192.0.2.1"));
        assertThrows(AuditContextException.class, () -> AuditContext.admin(0, "192.0.2.1"));
    }

    private static final class MemoryTarget implements AuditTarget {
        private AuditStamp insertion;
        private AuditStamp update;

        @Override public void setInsertionAudit(AuditStamp value) { insertion = value; }
        @Override public void setUpdateAudit(AuditStamp value) { update = value; }
    }
}
