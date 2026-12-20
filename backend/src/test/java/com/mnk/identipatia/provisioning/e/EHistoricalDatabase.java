package com.mnk.identipatia.provisioning.e;

import com.mnk.identipatia.provisioning.DriverDataSource;
import com.mnk.identipatia.provisioning.MigrationIntegrity;
import org.flywaydb.core.Flyway;
import org.testcontainers.containers.PostgreSQLContainer;

import javax.sql.DataSource;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;

/** Historical fixtures use the approved E target when run by the E supervisor. */
public final class EHistoricalDatabase implements AutoCloseable {
    public enum Scenario {
        PHONE("historical_phone", "identipat_user_phone_migration_test", List.of(12, 13)),
        IMAGE("historical_image", "identipat_image_migration_test", List.of(15, 16)),
        ADMISSION("historical_admission", "identipat_admission_migration_test", List.of(9, 10)),
        REPORTING("historical_reporting", "identipat_reporting_migration_test", List.of(4, 17)),
        GUIDES("historical_guides", "identipat_guidance_seed_migration_test", List.of(17));

        private final String name;
        private final String standaloneDatabase;
        private final List<Integer> targets;

        Scenario(String name, String standaloneDatabase, List<Integer> targets) {
            this.name = name;
            this.standaloneDatabase = standaloneDatabase;
            this.targets = targets;
        }

        void requireNextTarget(int completed, int requested) {
            if (completed < 0 || completed >= targets.size() || targets.get(completed) != requested) {
                throw new IllegalArgumentException("Historical migration target outside the fixed scenario");
            }
        }
    }

    private final Scenario scenario;
    private final DataSource source;
    private final EIsolatedDatabase.HistoricalTarget isolated;
    private final PostgreSQLContainer<?> standalone;
    private final List<Integer> completed = new ArrayList<>();

    private EHistoricalDatabase(Scenario scenario, DataSource source, EIsolatedDatabase.HistoricalTarget isolated,
                                PostgreSQLContainer<?> standalone) {
        this.scenario = scenario;
        this.source = source;
        this.isolated = isolated;
        this.standalone = standalone;
    }

    public static EHistoricalDatabase open(Scenario scenario) throws Exception {
        if (Boolean.getBoolean("identipat.e.historical")) {
            var isolated = EIsolatedDatabase.openHistorical(scenario.name);
            return new EHistoricalDatabase(scenario, isolated.dataSource(), isolated, null);
        }
        if (Boolean.getBoolean(EIntegralStopListener.ENABLED) || System.getenv("IDENTIPAT_E_APPROVAL_DIR") != null) {
            throw new IllegalStateException("Historical tests require their own E scope");
        }
        // Keep the existing standalone synthetic migration tests available to ordinary Maven/CI.
        var standalone = new PostgreSQLContainer<>("postgres:16").withDatabaseName(scenario.standaloneDatabase);
        try {
            standalone.start();
            var source = new DriverDataSource(standalone.getJdbcUrl(), standalone.getUsername(), standalone.getPassword());
            return new EHistoricalDatabase(scenario, source, null, standalone);
        } catch (RuntimeException failure) {
            try { standalone.stop(); } catch (RuntimeException cleanup) { failure.addSuppressed(cleanup); }
            throw failure;
        }
    }

    public Connection connection() throws SQLException { return source.getConnection(); }

    public void migrateTo(int version) throws Exception {
        scenario.requireNextTarget(completed.size(), version);
        Flyway flyway = Flyway.configure().dataSource(source).target(Integer.toString(version)).load();
        if (isolated != null) MigrationIntegrity.require(flyway.info().all());
        flyway.migrate();
        if (isolated != null) {
            flyway.validate();
            try (Connection connection = connection(); var sql = connection.createStatement();
                 var history = sql.executeQuery("SELECT version, success FROM public.flyway_schema_history "
                         + "ORDER BY installed_rank")) {
                for (int expected = 1; expected <= version; expected++) {
                    if (!history.next() || !Integer.toString(expected).equals(history.getString(1))
                            || !history.getBoolean(2)) throw new SQLException("Historical Flyway history differs");
                }
                if (history.next()) throw new SQLException("Historical Flyway history exceeds approved target");
            }
        }
        completed.add(version);
        if (isolated != null && completed.equals(scenario.targets)) {
            isolated.recordHistory(scenario.name, List.copyOf(completed));
        }
    }

    @Override public void close() {
        if (isolated == null) standalone.stop();
        else isolated.close();
    }
}
