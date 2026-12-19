package com.mnk.identipatia.provisioning.e;

import com.mnk.identipatia.provisioning.ProvisioningTarget;
import org.junit.jupiter.api.Test;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.Statement;
import java.util.UUID;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** E02: independent approved V17 destinations; Flyway runs the unchanged V18 resource. */
@org.junit.jupiter.api.parallel.ResourceLock("IDENTIPAT_E_PORT")
class EPreV18GuardIT {
    @Test void missingProvisioningGucRejectsWithoutRemovingSeeds() throws Exception {
        rejects("e02_missing_guc", null, false, null, null);
    }

    @Test void divergentProvisioningGucRejectsWithoutRemovingSeeds() throws Exception {
        rejects("e02_wrong_guc", null, true, "identipat.provisioning_mode", "WRONG");
    }

    @Test void divergentDestinationIdentityGucsRejectWithoutRemovingSeeds() throws Exception {
        try (EIsolatedDatabase.StagedV17 stage = EIsolatedDatabase.stageV17("e02_wrong_identity")) {
            Snapshot before = snapshot(stage);
            for (String[] mismatch : new String[][]{
                    {"identipat.expected_database", "wrong_database"},
                    {"identipat.expected_server_addr", "192.0.2.1"},
                    {"identipat.expected_server_port", "1"},
                    {"identipat.provisioning_id", "00000000-0000-0000-0000-000000000000"},
                    {"identipat.provisioning_started_at", "2099-01-01T00:00:00Z"}}) {
                assertThatThrownBy(() -> stage.attemptV18(true, mismatch[0], mismatch[1]))
                        .as(mismatch[0]).isInstanceOf(Exception.class);
                assertThat(snapshot(stage)).as(mismatch[0]).isEqualTo(before);
            }
            for (String field : new String[]{"database", "serverAddress", "port", "migratorRole"}) {
                assertThatThrownBy(() -> stage.attemptV18Against(mismatched(stage.target(), field)))
                        .as("bound target " + field).isInstanceOf(Exception.class);
                assertThat(snapshot(stage)).as("bound target " + field).isEqualTo(before);
            }
        }
    }

    private static ProvisioningTarget mismatched(ProvisioningTarget t, String field) {
        return new ProvisioningTarget(t.environment(), t.host(),
                field.equals("port") ? (t.port() == 65535 ? 65534 : t.port() + 1) : t.port(),
                field.equals("database") ? "d5_wrong_database" : t.database(),
                t.maintenanceDatabase(), t.controlRole(),
                field.equals("migratorRole") ? "d5_wrong_migrator" : t.migratorRole(),
                t.runtimeRole(), t.operationId(), t.approvalReference(),
                field.equals("serverAddress") ? "192.0.2.1" : t.expectedServerAddress());
    }

    @Test void operationalRowRejectsWithoutRemovingSeeds() throws Exception {
        rejects("e02_operational", c -> {
            try (PreparedStatement p = c.prepareStatement(
                    "INSERT INTO public.users (doi, doi_type, user_type, status) VALUES (?, 'DNI', 'STANDARD', 'A')")) {
                p.setString(1, "E02-" + UUID.randomUUID()); p.executeUpdate();
            }
        }, true, null, null);
    }

    @Test void missingProvisionalGuideRejectsWithoutRemovingOtherSeeds() throws Exception {
        rejects("e02_missing_seed", c -> {
            try (Statement s = c.createStatement()) {
                assertThat(s.executeUpdate("DELETE FROM public.protection_guides "
                        + "WHERE guide_id='00000000-0000-0000-0000-000000000101'"))
                        .isEqualTo(1);
            }
        }, true, null, null);
    }

    @Test void extraProvisionalGuideRejectsWithoutRemovingSeeds() throws Exception {
        rejects("e02_extra_seed", c -> {
            try (Statement s = c.createStatement()) {
                assertThat(s.executeUpdate("""
                        INSERT INTO public.protection_guides
                        (guide_id, protection_type, version, status, short_description,
                         next_steps_content_html, content_sha256, created_source, created_at)
                        SELECT '00000000-0000-0000-0000-000000000999', protection_type, 99,
                               'DRAFT', short_description, next_steps_content_html,
                               content_sha256, 'SYSTEM', clock_timestamp()
                        FROM public.protection_guides
                        WHERE guide_id='00000000-0000-0000-0000-000000000101'
                        """)).isEqualTo(1);
            }
        }, true, null, null);
    }

    @Test void modifiedProvisionalSeedRejectsWithoutRemovingSeeds() throws Exception {
        rejects("e02_changed_seed", c -> {
            try (Statement s = c.createStatement()) {
                assertThat(s.executeUpdate("UPDATE public.protection_guides "
                        + "SET content_sha256=repeat('a',64) "
                        + "WHERE guide_id='00000000-0000-0000-0000-000000000101'"))
                        .isEqualTo(1);
            }
        }, true, null, null);
    }

    @Test void catalogDriftRejectsWithoutMovingObjects() throws Exception {
        rejects("e02_catalog_drift", c -> {
            try (Statement s = c.createStatement()) {
                s.execute("ALTER TABLE public.users ADD COLUMN e02_unapproved_field integer");
            }
        }, true, null, null);
    }

    @Test void historyChecksumDriftRejectsBeforeV18() throws Exception {
        rejects("e02_history_drift", c -> {
            try (Statement s = c.createStatement()) {
                assertThat(s.executeUpdate("UPDATE public.flyway_schema_history "
                        + "SET checksum=checksum+1 WHERE version='17'"))
                        .isEqualTo(1);
            }
        }, true, null, null);
    }

    @Test void flywayRollbackRestoresSeedsAfterTheirRemovalWhenLaterDdlTimesOut() throws Exception {
        try (EIsolatedDatabase.StagedV17 stage = EIsolatedDatabase.stageV17("e02_rollback")) {
            Snapshot before = snapshot(stage);
            try (Connection holder = stage.migratorConnection();
                 Statement lock = holder.createStatement()) {
                holder.setAutoCommit(false);
                // V18 locks all 19 tables in its guard. This independent sequence is moved
                // only after seed removal and the table/column transformation.
                try (ResultSet ignored = lock.executeQuery(
                        "SELECT last_value FROM public.report_disclaimer_version_seq")) {
                    assertThat(ignored.next()).isTrue();
                }
                try (var executor = Executors.newSingleThreadExecutor()) {
                    var migration = executor.submit(() -> {
                        try {
                            stage.attemptV18(true, "lock_timeout", "3s");
                            return null;
                        } catch (Exception failure) {
                            return failure;
                        }
                    });
                    boolean reachedLaterDdl = false;
                    for (int i = 0; i < 20 && !migration.isDone(); i++) {
                        try (Connection observer = stage.controlConnection();
                             PreparedStatement p = observer.prepareStatement("""
                                     SELECT count(*) FROM pg_stat_activity
                                     WHERE datname=? AND wait_event_type='Lock'
                                       AND query LIKE '%ALTER SEQUENCE public."report_disclaimer_version_seq" SET SCHEMA%'
                                     """)) {
                            p.setString(1, stage.target().database());
                            try (ResultSet rows = p.executeQuery()) {
                                rows.next();
                                if (rows.getLong(1) > 0) { reachedLaterDdl = true; break; }
                            }
                        }
                        Thread.sleep(100);
                    }
                    assertThat(reachedLaterDdl).as("V18 reached DDL after seed deletion").isTrue();
                    assertThat(migration.get(10, TimeUnit.SECONDS)).isNotNull();
                } finally {
                    holder.rollback();
                }
            }
            assertThat(snapshot(stage)).isEqualTo(before);
        }
    }

    private static void rejects(String scenario, Mutation mutation, boolean bind,
            String overrideGuc, String overrideValue) throws Exception {
        try (EIsolatedDatabase.StagedV17 stage = EIsolatedDatabase.stageV17(scenario)) {
            if (mutation != null) try (Connection c = stage.migratorConnection()) {
                mutation.apply(c);
            }
            Snapshot before = snapshot(stage);
            assertThatThrownBy(() -> stage.attemptV18(bind, overrideGuc, overrideValue))
                    .as(scenario).isInstanceOf(Exception.class);
            assertThat(snapshot(stage)).isEqualTo(before);
        }
    }

    private static Snapshot snapshot(EIsolatedDatabase.StagedV17 stage) throws Exception {
        try (Connection c = stage.migratorConnection()) {
            return new Snapshot(
                    scalar(c, "SELECT count(*)::text FROM public.flyway_schema_history"),
                    scalar(c, "SELECT coalesce(md5(string_agg(row_to_json(t)::text, ',' "
                            + "ORDER BY guide_id)), '') FROM public.protection_guides t"),
                    scalar(c, "SELECT coalesce(md5(string_agg(row_to_json(t)::text, ',' "
                            + "ORDER BY protection_type)), '') FROM public.protection_guide_version_counters t"),
                    scalar(c, "SELECT coalesce(md5(string_agg(row_to_json(t)::text, ',' "
                            + "ORDER BY disclaimer_id)), '') FROM public.report_disclaimers t"),
                    scalar(c, "SELECT coalesce(md5(string_agg(row_to_json(t)::text, ',' "
                            + "ORDER BY installed_rank)), '') FROM public.flyway_schema_history t"),
                    scalar(c, "SELECT count(*)::text FROM public.users"),
                    scalar(c, "SELECT count(*)::text FROM pg_namespace "
                            + "WHERE nspname='USR_IDENTIPAT_IA'"),
                    scalar(c, "SELECT count(*)::text FROM pg_attribute a "
                            + "JOIN pg_class t ON t.oid=a.attrelid "
                            + "JOIN pg_namespace n ON n.oid=t.relnamespace "
                            + "WHERE n.nspname='public' AND t.relname='users' "
                            + "AND a.attnum>0 AND NOT a.attisdropped"));
        }
    }

    private static String scalar(Connection c, String sql) throws Exception {
        try (Statement s = c.createStatement(); ResultSet rows = s.executeQuery(sql)) {
            assertThat(rows.next()).isTrue();
            return rows.getString(1);
        }
    }

    private record Snapshot(String historyCount, String guides, String counters,
            String disclaimers, String history, String users, String physicalSchema,
            String userColumns) {}
    @FunctionalInterface private interface Mutation { void apply(Connection c) throws Exception; }
}
