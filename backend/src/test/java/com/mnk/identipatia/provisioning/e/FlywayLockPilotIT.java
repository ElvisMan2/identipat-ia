package com.mnk.identipatia.provisioning.e;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.parallel.ResourceLock;

import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.Statement;
import java.time.Duration;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.*;

/** Four approved, isolated destinations only. Never selected by the integral E runner. */
@ResourceLock("IDENTIPAT_E_PORT")
@org.junit.jupiter.api.TestMethodOrder(org.junit.jupiter.api.MethodOrderer.OrderAnnotation.class)
class FlywayLockPilotIT {
    @org.junit.jupiter.api.Order(1)
    @Test void p01TransactionalLockReproducesBoundedBlock() throws Exception {
        try (var db = EIsolatedDatabase.stageV17("pilot_p01")) {
            var pool = Executors.newSingleThreadExecutor();
            try {
            Future<?> migration = pool.submit(() -> {
                try { db.attemptV18Pilot("pilot_p01", false, "lock_timeout", "3s"); }
                catch (Exception e) { throw new RuntimeException(e); }
            });
            boolean blocked = false;
            long deadline = System.nanoTime() + Duration.ofSeconds(20).toNanos();
            while (!migration.isDone() && System.nanoTime() < deadline) {
                try (Connection c = db.migratorConnection(); Statement s = c.createStatement();
                     ResultSet rs = s.executeQuery("SELECT a.pid,a.application_name,b.pid,b.application_name,"
                             + "l.mode FROM pg_stat_activity a JOIN pg_stat_activity b "
                             + "ON b.pid=ANY(pg_blocking_pids(a.pid)) "
                             + "JOIN pg_locks l ON l.pid=b.pid AND l.granted "
                             + "AND l.relation='public.flyway_schema_history'::regclass "
                             + "WHERE a.datname='d5_pilot_p01' AND a.wait_event_type='Lock'")) {
                    if (rs.next()) {
                        blocked = true;
                        java.nio.file.Files.writeString(java.nio.file.Path.of(System.getenv("IDENTIPAT_E_PILOT_EVIDENCE")),
                                "{\"event\":\"blocked\",\"waiterPid\":" + rs.getInt(1)
                                        + ",\"waiterApplication\":\"" + rs.getString(2)
                                        + "\",\"blockerPid\":" + rs.getInt(3)
                                        + ",\"blockerApplication\":\"" + rs.getString(4)
                                        + "\",\"lockMode\":\"" + rs.getString(5) + "\"}\n",
                                java.nio.file.StandardOpenOption.CREATE, java.nio.file.StandardOpenOption.APPEND);
                    }
                }
                Thread.sleep(100);
            }
            java.util.concurrent.ExecutionException failure = assertThrows(
                    java.util.concurrent.ExecutionException.class,
                    () -> migration.get(20, TimeUnit.SECONDS));
            assertTrue(blocked, "P01 must observe the original lock wait");
            assertTrue(hasSqlState(failure, "55P03"),
                    "P01 expected only PostgreSQL lock_timeout (55P03); infrastructure/migration errors fail the scenario");
            assertEquals(17, db.successfulHistoryCount());
            } finally { pool.shutdownNow(); }
        }
    }

    @org.junit.jupiter.api.Order(2)
    @Test void p02SessionLockMigratesV18Atomically() throws Exception {
        try (var db = EIsolatedDatabase.stageV17("pilot_p02")) {
            assertTimeoutPreemptively(Duration.ofMinutes(3),
                    () -> db.attemptV18Pilot("pilot_p02", true, null, null));
            assertEquals(18, db.successfulHistoryCount());
        }
    }

    @org.junit.jupiter.api.Order(3)
    @Test void p03ConcurrentMigratorsSerializeSameHistory() throws Exception {
        try (var db = EIsolatedDatabase.stageV17("pilot_p03")) {
            var pool = Executors.newFixedThreadPool(2);
            try {
            var gate = new java.util.concurrent.CountDownLatch(1);
            java.util.concurrent.Callable<Void> action = () -> {
                gate.await();
                db.attemptV18Pilot("pilot_p03", true, null, null);
                return null;
            };
            var first = pool.submit(action); var second = pool.submit(action);
            gate.countDown();
            boolean observedAdvisory = false;
            long deadline = System.nanoTime() + Duration.ofSeconds(30).toNanos();
            while ((!first.isDone() || !second.isDone()) && System.nanoTime() < deadline) {
                try (Connection c = db.migratorConnection(); Statement s = c.createStatement();
                     ResultSet rs = s.executeQuery("SELECT count(*) FROM pg_locks l JOIN pg_stat_activity a "
                             + "ON a.pid=l.pid WHERE a.datname='d5_pilot_p03' "
                             + "AND a.application_name LIKE 'pilot_p03_%' "
                             + "AND l.locktype='advisory' AND l.granted")) {
                    rs.next();
                    long holders = rs.getLong(1);
                    assertTrue(holders <= 1, "only one Flyway advisory holder is permitted");
                    observedAdvisory |= holders == 1;
                }
                Thread.sleep(25);
            }
            first.get(3, TimeUnit.MINUTES); second.get(3, TimeUnit.MINUTES);
            assertTrue(observedAdvisory, "pilot must observe the session advisory lock");
            assertEquals(18, db.successfulHistoryCount());
            } finally { pool.shutdownNow(); }
        }
    }

    @org.junit.jupiter.api.Order(4)
    @Test void p04LateFailureRollsBackV18WritesAndReleasesSessionLock() throws Exception {
        try (var db = EIsolatedDatabase.stageV17("pilot_p04")) {
            PilotSnapshot before = snapshot(db);
            var pool = Executors.newSingleThreadExecutor();
            try (Connection holder = db.migratorConnection(); Statement lock = holder.createStatement()) {
                holder.setAutoCommit(false);
                try (ResultSet ignored = lock.executeQuery(
                        "SELECT last_value FROM public.report_disclaimer_version_seq")) {
                    assertTrue(ignored.next());
                }
                Future<Exception> migration = pool.submit(() -> {
                    try {
                        db.attemptV18Pilot("pilot_p04", true, "lock_timeout", "8s");
                        return null;
                    } catch (Exception failure) {
                        return failure;
                    }
                });
                boolean reachedLateDdl = false;
                long deadline = System.nanoTime() + Duration.ofSeconds(7).toNanos();
                while (!migration.isDone() && System.nanoTime() < deadline) {
                    try (Connection observer = db.controlConnection(); Statement s = observer.createStatement();
                         ResultSet rs = s.executeQuery("SELECT count(*) FROM pg_stat_activity "
                                 + "WHERE datname='d5_pilot_p04' AND application_name LIKE 'pilot_p04_%' "
                                 + "AND wait_event_type='Lock' AND query LIKE '%ALTER SEQUENCE%report_disclaimer_version_seq%SET SCHEMA%'")) {
                        rs.next();
                        if (rs.getLong(1) > 0) { reachedLateDdl = true; break; }
                    }
                    Thread.sleep(100);
                }
                assertTrue(reachedLateDdl,
                        "P04 must observe V18 blocked at later DDL after its earlier write operations");
                Exception failure = migration.get(12, TimeUnit.SECONDS);
                assertNotNull(failure, "P04 must fail at the controlled late lock timeout");
                assertTrue(hasSqlState(failure, "55P03"),
                        "P04 expected only PostgreSQL lock_timeout (55P03)");
                assertEquals(0, advisoryLocks(db, "pilot_p04_%"),
                        "Flyway must release its session advisory lock on failure");
            } finally {
                pool.shutdownNow();
            }
            assertEquals(before, snapshot(db),
                    "V18 writes and history must be restored by the migration transaction rollback");
        }
    }

    private static boolean hasSqlState(Throwable failure, String state) {
        for (Throwable current = failure; current != null; current = current.getCause()) {
            if (current instanceof java.sql.SQLException sql && state.equals(sql.getSQLState())) return true;
            if (current instanceof java.sql.SQLException sql) {
                for (java.sql.SQLException next = sql.getNextException(); next != null; next = next.getNextException())
                    if (state.equals(next.getSQLState())) return true;
            }
        }
        return false;
    }

    private static long advisoryLocks(EIsolatedDatabase.StagedV17 db, String applicationPattern)
            throws Exception {
        try (Connection c = db.controlConnection(); java.sql.PreparedStatement p = c.prepareStatement(
                "SELECT count(*) FROM pg_locks l JOIN pg_stat_activity a ON a.pid=l.pid "
                        + "WHERE a.datname=? AND a.usename='d5_migrator' "
                        + "AND a.application_name LIKE ? AND l.locktype='advisory'")) {
            p.setString(1, "d5_pilot_p04"); p.setString(2, applicationPattern);
            try (ResultSet rs = p.executeQuery()) { assertTrue(rs.next()); return rs.getLong(1); }
        }
    }

    private static PilotSnapshot snapshot(EIsolatedDatabase.StagedV17 db) throws Exception {
        try (Connection c = db.migratorConnection(); Statement s = c.createStatement()) {
            return new PilotSnapshot(
                    scalar(s, "SELECT count(*)::text FROM public.flyway_schema_history"),
                    scalar(s, "SELECT coalesce(md5(string_agg(row_to_json(t)::text, ',' ORDER BY guide_id)), '') FROM public.protection_guides t"),
                    scalar(s, "SELECT coalesce(md5(string_agg(row_to_json(t)::text, ',' ORDER BY protection_type)), '') FROM public.protection_guide_version_counters t"),
                    scalar(s, "SELECT coalesce(md5(string_agg(row_to_json(t)::text, ',' ORDER BY disclaimer_id)), '') FROM public.report_disclaimers t"),
                    scalar(s, "SELECT coalesce(md5(string_agg(row_to_json(t)::text, ',' ORDER BY installed_rank)), '') FROM public.flyway_schema_history t"),
                    scalar(s, "SELECT count(*)::text FROM public.users"),
                    scalar(s, "SELECT count(*)::text FROM pg_namespace WHERE nspname='USR_IDENTIPAT_IA'"),
                    scalar(s, "SELECT count(*)::text FROM pg_attribute a JOIN pg_class t ON t.oid=a.attrelid JOIN pg_namespace n ON n.oid=t.relnamespace WHERE n.nspname='public' AND t.relname='users' AND a.attnum>0 AND NOT a.attisdropped"));
        }
    }

    private static String scalar(Statement s, String sql) throws Exception {
        try (ResultSet rs = s.executeQuery(sql)) { assertTrue(rs.next()); return rs.getString(1); }
    }

    private record PilotSnapshot(String historyCount, String guides, String counters,
            String disclaimers, String history, String users, String physicalSchema, String userColumns) { }
}
