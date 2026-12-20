package com.mnk.identipatia.provisioning.e;

import org.junit.jupiter.api.Test;
import org.junit.platform.engine.TestExecutionResult;
import org.postgresql.util.PSQLException;
import org.postgresql.util.ServerErrorMessage;

import java.sql.Connection;
import java.sql.SQLException;
import java.sql.SQLTimeoutException;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

class EPostgresReadinessTest {
    private static final Duration BUDGET = Duration.ofMillis(450);
    private final AtomicLong nanos = new AtomicLong();
    private final AtomicInteger attempts = new AtomicInteger();
    private final Connection connection = mock(Connection.class);

    @Test
    void immediateLoginReturnsWithoutPausing() throws Exception {
        assertSame(connection, connect(timeout -> {
            assertEquals(BUDGET, timeout);
            return connection;
        }));
        assertEquals(1, attempts.get());
        assertEquals(0, nanos.get());
    }

    @Test
    void startupRejectionCanBeFollowedBySuccessfulLogin() throws Exception {
        assertSame(connection, connect(timeout -> {
            if (attempts.get() == 1) throw startingUp();
            assertEquals(Duration.ofMillis(250), timeout);
            return connection;
        }));
        assertEquals(2, attempts.get());
    }

    @Test
    void startupRejectionsExhaustTheBudgetWithoutAnotherLogin() {
        var timeout = assertThrows(SQLTimeoutException.class, () -> connect(ignored -> {
            throw startingUp();
        }));
        assertEquals(3, attempts.get());
        assertEquals(BUDGET.toNanos(), nanos.get());
        assertEquals("57P03", timeout.getSQLState());
        assertInstanceOf(PSQLException.class, timeout.getCause());
    }

    @Test
    void authenticationTlsAndOtherServerStatesFailOnTheFirstAttempt() {
        for (SQLException failure : List.of(
                serverError("28P01", "password authentication failed"),
                new SQLException("TLS handshake rejected", "08006"),
                serverError("57P03", "the database system is shutting down"),
                serverError("57P03", "the database system is in recovery mode"),
                new SQLException("the database system is starting up", "57P03"))) {
            attempts.set(0);
            assertSame(failure, assertThrows(SQLException.class, () -> connect(ignored -> {
                throw failure;
            })));
            assertEquals(1, attempts.get());
            assertEquals(0, nanos.get());
        }
    }

    @Test
    void successfulLoginAfterTheDeadlineIsClosed() throws SQLException {
        assertThrows(SQLTimeoutException.class, () -> connect(ignored -> {
            nanos.set(BUDGET.toNanos());
            return connection;
        }));
        verify(connection).close();
    }

    @Test
    void failFastStopsALoginRetryBeforeItCanStart() {
        var gate = new EIntegralStopListener(true);
        gate.testPlanExecutionStarted(null);
        var stopped = assertThrows(IllegalStateException.class, () ->
                EPostgresReadiness.connect(timeout -> {
                    attempts.incrementAndGet();
                    throw startingUp();
                }, BUDGET, nanos::get, pause -> {
                    nanos.addAndGet(pause.toNanos());
                    gate.executionFinished(null, TestExecutionResult.failed(new AssertionError("synthetic failure")));
                }, gate::requireOpen));
        assertEquals("E integral destination gate closed", stopped.getMessage());
        assertEquals(1, attempts.get());
    }

    private Connection connect(EPostgresReadiness.Login login) throws SQLException, InterruptedException {
        return EPostgresReadiness.connect(timeout -> {
            attempts.incrementAndGet();
            return login.open(timeout);
        }, BUDGET, nanos::get, pause -> nanos.addAndGet(pause.toNanos()), () -> {});
    }

    private static PSQLException startingUp() {
        return serverError("57P03", "the database system is starting up");
    }

    private static PSQLException serverError(String sqlState, String message) {
        return new PSQLException(new ServerErrorMessage("SFATAL\0C" + sqlState + "\0M" + message + "\0\0"));
    }
}
