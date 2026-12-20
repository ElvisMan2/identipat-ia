package com.mnk.identipatia.provisioning.e;

import org.junit.jupiter.api.Order;
import org.junit.jupiter.api.Test;
import org.junit.platform.launcher.TestExecutionListener;
import org.junit.platform.launcher.core.LauncherDiscoveryRequestBuilder;
import org.junit.platform.launcher.core.LauncherFactory;
import org.junit.platform.launcher.listeners.SummaryGeneratingListener;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.test.context.junit.jupiter.SpringJUnitConfig;

import java.util.ServiceLoader;
import java.time.Instant;
import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.sql.SQLException;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;
import static org.junit.platform.engine.discovery.DiscoverySelectors.selectClass;

class EIntegralStopListenerTest {
    private static EIntegralStopListener gate;
    private static final AtomicInteger starts = new AtomicInteger();

    @Test
    void gateRequiresListenerInstallation() {
        assertThrows(IllegalStateException.class, () -> new EIntegralStopListener(true).requireOpen());
        assertTrue(ServiceLoader.load(TestExecutionListener.class).stream()
                .anyMatch(provider -> provider.type() == EIntegralStopListener.class));
    }

    @Test
    void gateRejectsMissingOrExpiredScopeBeforeTheNextDestination() {
        var now = Instant.parse("2026-12-19T23:30:00Z");
        assertDoesNotThrow(() -> EIntegralStopListener.requireScopeExpiry(now, now.plusSeconds(1).toString()));
        assertThrows(IllegalStateException.class, () -> EIntegralStopListener.requireScopeExpiry(now, null));
        assertThrows(IllegalStateException.class, () -> EIntegralStopListener.requireScopeExpiry(now, now.toString()));
    }

    @Test
    void successfulClassKeepsNextStartAvailable() {
        var summary = execute(SuccessfulStart.class, LaterStart.class);
        assertEquals(2, starts.get());
        assertEquals(2, summary.getTestsSucceededCount());
    }

    @Test
    void assertionFailureBlocksTheNextClassBeforeItsSimulatedContainerStart() {
        var summary = execute(AssertionFailure.class, LaterStart.class);
        assertEquals(1, starts.get());
        assertEquals(2, summary.getTestsFailedCount());
        assertEquals("E integral destination gate closed",
                summary.getFailures().getLast().getException().getMessage());
    }

    @Test
    void springContextFailureClosesGateBeforeTheNextClass() {
        var summary = execute(BrokenSpringContext.class, LaterStart.class);
        assertEquals(0, starts.get());
        assertEquals(2, summary.getTestsFailedCount());
        assertTrue(summary.getFailures().getFirst().getException().getMessage()
                .contains("Failed to load ApplicationContext"));
        assertEquals("E integral destination gate closed",
                summary.getFailures().getLast().getException().getMessage());
    }

    @Test
    void reviewedAssertionOrKnownFixtureFailureAllowsAnIndependentDestinationAfterVerifiedCleanup() {
        for (var scenario : new Class<?>[]{ReviewedAssertion.class, KnownFixtureFailure.class}) {
            var summary = execute(scenario, LaterStart.class);
            assertEquals(2, starts.get());
            assertEquals(1, summary.getTestsFailedCount());
            assertEquals(1, summary.getTestsSucceededCount());
        }
    }

    @Test
    void missingCleanupCriticalCauseOrUnknownExceptionStopsEvenOnReviewedMethod() {
        for (var scenario : new Class<?>[]{MissingCleanup.class, CriticalCause.class, UnknownFailure.class}) {
            var summary = execute(scenario, LaterStart.class);
            assertEquals(1, starts.get());
            assertEquals("E integral destination gate closed",
                    summary.getFailures().getLast().getException().getMessage());
        }
    }

    @Test
    void recordsRedactedTestAndCauseBeforeTheUnchangedStopSignal() {
        var output = new ByteArrayOutputStream();
        var original = System.err;
        try (var capture = new PrintStream(output, true, StandardCharsets.UTF_8)) {
            System.setErr(capture);
            var summary = execute(SqlFailure.class, LaterStart.class);
            assertEquals(1, starts.get());
            assertEquals(2, summary.getTestsFailedCount());
        } finally {
            System.setErr(original);
        }
        String evidence = output.toString(StandardCharsets.UTF_8);
        assertTrue(evidence.contains("SqlFailure#failAfterStart"));
        assertTrue(evidence.contains("exception=java.sql.SQLException sqlstate=42501"));
        assertFalse(evidence.contains("synthetic-sensitive-message"));
        assertTrue(evidence.indexOf("E_STOP_DETAIL: ") < evidence.indexOf("E_INTEGRAL_STOP: FAILED"));
    }

    private static org.junit.platform.launcher.listeners.TestExecutionSummary execute(
            Class<?> first, Class<?> second) {
        gate = new EIntegralStopListener(true);
        starts.set(0);
        var summary = new SummaryGeneratingListener();
        LauncherFactory.create().execute(LauncherDiscoveryRequestBuilder.request()
                .selectors(selectClass(first), selectClass(second))
                .configurationParameter("junit.jupiter.testclass.order.default",
                        "org.junit.jupiter.api.ClassOrderer$OrderAnnotation")
                .configurationParameter("junit.jupiter.execution.parallel.enabled", "false")
                .build(), gate, summary);
        return summary.getSummary();
    }

    private static void simulatedContainerStart() {
        gate.requireOpen();
        starts.incrementAndGet();
    }

    @Order(1)
    static class SuccessfulStart {
        @Test void start() { simulatedContainerStart(); }
    }

    @Order(1)
    static class AssertionFailure {
        @Test void failAfterStart() {
            simulatedContainerStart();
            fail("Expected synthetic failure");
        }
    }

    @Order(1)
    static class SqlFailure {
        @Test void failAfterStart() throws SQLException {
            simulatedContainerStart();
            throw new SQLException("synthetic-sensitive-message", "42501");
        }
    }

    @Order(1)
    static class ReviewedAssertion {
        @Test @EIntegralStopListener.FunctionalScenario void failAfterStart() {
            simulatedContainerStart();
            gate.recordAuthorized("reviewed");
            try { fail("Local behavior failed"); }
            finally { gate.recordCleanup("reviewed"); }
        }
    }

    @Order(1)
    static class KnownFixtureFailure {
        @Test @EIntegralStopListener.FunctionalScenario void failAfterStart() {
            simulatedContainerStart();
            gate.recordAuthorized("reviewed");
            try { throw new EIntegralStopListener.FixtureFailure(new java.sql.SQLException("CHECK", "23514")); }
            finally { gate.recordCleanup("reviewed"); }
        }
    }

    @Order(1)
    static class MissingCleanup {
        @Test @EIntegralStopListener.FunctionalScenario void failAfterStart() {
            simulatedContainerStart();
            gate.recordAuthorized("reviewed");
            fail("Without cleanup proof");
        }
    }

    @Order(1)
    static class CriticalCause {
        @Test @EIntegralStopListener.FunctionalScenario void failAfterStart() {
            simulatedContainerStart();
            gate.recordAuthorized("reviewed");
            try { fail("Wrapped TLS failure", new javax.net.ssl.SSLException("TLS")); }
            finally { gate.recordCleanup("reviewed"); }
        }
    }

    @Order(1)
    static class UnknownFailure {
        @Test @EIntegralStopListener.FunctionalScenario void failAfterStart() {
            simulatedContainerStart();
            gate.recordAuthorized("reviewed");
            try { throw new IllegalStateException("Unexpected infrastructure outcome"); }
            finally { gate.recordCleanup("reviewed"); }
        }
    }

    @Order(1)
    @SpringJUnitConfig(BrokenSpringContext.Config.class)
    static class BrokenSpringContext {
        @Test void shouldNotReachBody() { simulatedContainerStart(); }

        @Configuration(proxyBeanMethods = false)
        static class Config {
            @Bean String broken() { throw new IllegalStateException("Expected synthetic context failure"); }
        }
    }

    @Order(2)
    static class LaterStart {
        @Test void start() { simulatedContainerStart(); }
    }
}
