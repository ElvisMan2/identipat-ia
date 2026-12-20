package com.mnk.identipatia.provisioning.e;

import org.postgresql.util.PSQLException;

import java.sql.Connection;
import java.sql.SQLException;
import java.time.Duration;
import java.util.function.LongSupplier;

/** Waits only for the initial login to a newly started, scoped PostgreSQL container. */
final class EPostgresReadiness {
    static final Duration TIMEOUT = Duration.ofSeconds(20);
    private static final long POLL_NANOS = Duration.ofMillis(200).toNanos();
    private static final long LOGIN_NANOS = Duration.ofSeconds(2).toNanos();

    @FunctionalInterface
    interface Login {
        Connection open(Duration loginTimeout) throws SQLException;
    }

    @FunctionalInterface
    interface Pause {
        void sleep(Duration duration) throws InterruptedException;
    }

    private EPostgresReadiness() {}

    static Connection connect(Login login) throws SQLException, InterruptedException {
        return connect(login, TIMEOUT, System::nanoTime, Thread::sleep,
                EIntegralStopListener::requireDestinationStart);
    }

    static Connection connect(Login login, Duration budget, LongSupplier nanoTime, Pause pause,
            Runnable requireDestinationStart) throws SQLException, InterruptedException {
        long start = nanoTime.getAsLong();
        long budgetNanos = budget.toNanos();
        PSQLException lastStartup = null;
        while (true) {
            requireDestinationStart.run();
            if (Thread.currentThread().isInterrupted()) throw new InterruptedException("PostgreSQL readiness cancelled");
            long remaining = budgetNanos - (nanoTime.getAsLong() - start);
            // A timeout of zero is unbounded in pgjdbc. Never start an attempt that would round to zero.
            if (remaining < Duration.ofMillis(1).toNanos()) throw expired(lastStartup);
            Connection connection;
            try {
                connection = login.open(Duration.ofNanos(Math.min(remaining, LOGIN_NANOS)));
            } catch (SQLException failure) {
                if (!(failure instanceof PSQLException postgres) || !isStartingUp(postgres)) throw failure;
                lastStartup = postgres;
                remaining = budgetNanos - (nanoTime.getAsLong() - start);
                if (remaining <= 0) throw expired(lastStartup);
                try {
                    pause.sleep(Duration.ofNanos(Math.min(remaining, POLL_NANOS)));
                } catch (InterruptedException interrupted) {
                    Thread.currentThread().interrupt();
                    throw interrupted;
                }
                continue;
            }
            if (nanoTime.getAsLong() - start >= budgetNanos) {
                SQLException timeout = expired(lastStartup);
                try { connection.close(); } catch (SQLException closeFailure) { timeout.addSuppressed(closeFailure); }
                throw timeout;
            }
            return connection;
        }
    }

    private static boolean isStartingUp(PSQLException failure) {
        // 57P03 alone also covers shutdown and recovery. Match the server's startup message, not the driver wrapper.
        return "57P03".equals(failure.getSQLState())
                && failure.getServerErrorMessage() != null
                && "the database system is starting up".equals(failure.getServerErrorMessage().getMessage());
    }

    private static SQLException expired(PSQLException lastStartup) {
        return new java.sql.SQLTimeoutException("Initial PostgreSQL readiness deadline exceeded",
                lastStartup == null ? null : lastStartup.getSQLState(), lastStartup);
    }
}
