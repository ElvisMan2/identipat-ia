package com.mnk.identipatia.provisioning.e;

import org.junit.platform.engine.support.descriptor.MethodSource;
import org.junit.platform.engine.support.descriptor.ClassSource;
import org.junit.platform.engine.TestExecutionResult;
import org.junit.platform.launcher.TestExecutionListener;
import org.junit.platform.launcher.TestIdentifier;
import org.junit.platform.launcher.TestPlan;

import java.util.concurrent.atomic.AtomicReference;
import java.util.Arrays;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;
import java.time.Instant;
import java.sql.SQLException;

/** Closes the E destination gate in the same JVM that observes JUnit results. */
public final class EIntegralStopListener implements TestExecutionListener {
    private enum State { UNINSTALLED, READY, STOPPED }

    static final String ENABLED = "identipat.e.integral.failFast";
    private static final AtomicReference<State> SHARED_STATE = new AtomicReference<>(State.UNINSTALLED);
    private static final AtomicReference<Destination> SHARED_DESTINATION = new AtomicReference<>();
    private final AtomicReference<State> state;
    private final AtomicReference<Destination> destination;
    private final boolean enabled;

    /** Opt in only after reviewing the method's assertions as functional behavior. */
    @Target(ElementType.METHOD)
    @Retention(RetentionPolicy.RUNTIME)
    public @interface FunctionalScenario {}

    /** A verified fixture violation from the explicitly scoped setup write. */
    public static final class FixtureFailure extends RuntimeException {
        public FixtureFailure(Throwable cause) {
            super("Approved scenario fixture rejected by a known data constraint", cause);
        }
    }

    private record Destination(String scenario, boolean closed) {}

    public EIntegralStopListener() {
        this(Boolean.getBoolean(ENABLED), SHARED_STATE, SHARED_DESTINATION);
    }

    EIntegralStopListener(boolean enabled) {
        this(enabled, new AtomicReference<>(State.UNINSTALLED), new AtomicReference<>());
    }

    private EIntegralStopListener(boolean enabled, AtomicReference<State> state,
                                  AtomicReference<Destination> destination) {
        this.enabled = enabled;
        this.state = state;
        this.destination = destination;
    }

    static void requireDestinationStart() {
        if (!Boolean.getBoolean(ENABLED)) return;
        requireOpen(SHARED_STATE.get());
        requireScopeExpiry(Instant.now(), System.getProperty("identipat.e.scope.expiresUtc"));
    }

    static void requireScopeExpiry(Instant current, String expires) {
        if (expires == null || !current.isBefore(Instant.parse(expires))) {
            throw new IllegalStateException("E scope missing or expired at destination start");
        }
    }

    static void requireNewDestination() {
        requireDestinationStart();
        if (Boolean.getBoolean(ENABLED) && SHARED_DESTINATION.get() != null) {
            throw new IllegalStateException("E destination lifecycle overlaps an earlier destination");
        }
    }

    static void authorized(String scenario) {
        if (Boolean.getBoolean(ENABLED)) recordAuthorized(SHARED_DESTINATION, scenario);
    }

    static void cleanedUp(String scenario) {
        if (Boolean.getBoolean(ENABLED)) recordCleanup(SHARED_DESTINATION, scenario);
    }

    void recordAuthorized(String scenario) {
        recordAuthorized(destination, scenario);
    }

    void recordCleanup(String scenario) {
        recordCleanup(destination, scenario);
    }

    private static void recordAuthorized(AtomicReference<Destination> slot, String scenario) {
        if (!slot.compareAndSet(null, new Destination(scenario, false))) {
            throw new IllegalStateException("E destination lifecycle overlaps an earlier destination");
        }
    }

    private static void recordCleanup(AtomicReference<Destination> slot, String scenario) {
        var current = slot.get();
        if (current == null || current.closed() || !current.scenario().equals(scenario)
                || !slot.compareAndSet(current, new Destination(scenario, true))) {
            throw new IllegalStateException("E destination cleanup proof does not match");
        }
    }

    void requireOpen() {
        requireOpen(state.get());
    }

    private static void requireOpen(State state) {
        if (state != State.READY) {
            throw new IllegalStateException("E integral destination gate closed");
        }
    }

    @Override
    public void testPlanExecutionStarted(TestPlan plan) {
        if (enabled) state.compareAndSet(State.UNINSTALLED, State.READY);
    }

    @Override
    public void executionFinished(TestIdentifier identifier, TestExecutionResult result) {
        if (!enabled) return;
        if (identifier == null) {
            stop(TestExecutionResult.Status.FAILED, "missing-identifier", null, null);
            return;
        }
        var completed = destination.getAndUpdate(value -> value != null && value.closed() ? null : value);
        if (identifier.getSource().orElse(null) instanceof ClassSource
                && completed != null && !completed.closed()) {
            stop(TestExecutionResult.Status.FAILED, "cleanup-unverified", identifier, result.getThrowable().orElse(null));
            return;
        }
        if (result.getStatus() == TestExecutionResult.Status.SUCCESSFUL) return;
        if (state.get() == State.READY && completed != null && completed.closed()
                && identifier.isTest() && result.getStatus() == TestExecutionResult.Status.FAILED
                && identifier.getSource().orElse(null) instanceof MethodSource method
                && result.getThrowable().filter(error -> recoverable(method, error)).isPresent()) {
            System.err.println("E_FUNCTIONAL_FAILURE: " + completed.scenario()
                    + " " + method.getClassName() + "#" + method.getMethodName());
            return;
        }
        stop(result.getStatus(), "unclassified", identifier, result.getThrowable().orElse(null));
    }

    private void stop(TestExecutionResult.Status status, String reason, TestIdentifier identifier, Throwable failure) {
        if (state.getAndSet(State.STOPPED) == State.STOPPED) return;
        // The supervisor can terminate the fork before Surefire writes its report.
        // Keep only structural metadata, never exception messages or test display names.
        String detail;
        try {
            detail = describeStop(reason, identifier, failure);
        } catch (RuntimeException diagnosticFailure) {
            detail = "reason=diagnostic-unavailable";
        }
        System.err.println("E_STOP_DETAIL: " + detail + "\nE_INTEGRAL_STOP: " + status);
    }

    private static String describeStop(String reason, TestIdentifier identifier, Throwable failure) {
        var source = identifier == null ? null : identifier.getSource().orElse(null);
        String location = switch (source) {
            case MethodSource method -> method.getClassName() + "#" + method.getMethodName();
            case ClassSource type -> type.getClassName();
            case null, default -> "unknown";
        };
        var detail = new StringBuilder("reason=").append(reason).append(" test=").append(location);
        for (int depth = 0; failure != null && depth < 6; depth++, failure = failure.getCause()) {
            detail.append(" exception=").append(failure.getClass().getName());
            if (failure instanceof SQLException sql && sql.getSQLState() != null
                    && sql.getSQLState().matches("[0-9A-Z]{5}")) {
                detail.append(" sqlstate=").append(sql.getSQLState());
            }
            Arrays.stream(failure.getStackTrace())
                    .filter(frame -> frame.getClassName().startsWith("com.mnk.identipatia."))
                    .findFirst()
                    .ifPresent(frame -> detail.append(" site=").append(frame.getClassName())
                            .append('#').append(frame.getMethodName()).append(':').append(frame.getLineNumber()));
        }
        return detail.toString();
    }

    private static boolean recoverable(MethodSource method, Throwable error) {
        try {
            if (!method.getJavaMethod().isAnnotationPresent(FunctionalScenario.class)) return false;
        } catch (RuntimeException unresolvedMethod) {
            return false;
        }
        if (error.getSuppressed().length != 0) return false;
        if (!(error instanceof FixtureFailure)
                && (!(error instanceof AssertionError) || error.getCause() != null)) return false;
        // A failing setup/teardown method cannot stand in for a failure in the test body.
        return Arrays.stream(error.getStackTrace()).anyMatch(frame ->
                frame.getClassName().equals(method.getClassName())
                        && frame.getMethodName().equals(method.getMethodName()));
    }
}
