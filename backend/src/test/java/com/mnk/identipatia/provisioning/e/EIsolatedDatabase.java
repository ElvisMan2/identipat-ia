package com.mnk.identipatia.provisioning.e;

import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.mnk.identipatia.audit.TechnicalIdentityProvider;
import com.mnk.identipatia.provisioning.BootstrapManifest;
import com.mnk.identipatia.provisioning.BootstrapRunner;
import com.mnk.identipatia.provisioning.BoundFlywayDataSource;
import com.mnk.identipatia.provisioning.DbIdentity;
import com.mnk.identipatia.provisioning.DriverDataSource;
import com.mnk.identipatia.provisioning.PrivilegePlan;
import com.mnk.identipatia.provisioning.MigrationIntegrity;
import com.mnk.identipatia.provisioning.ProvisioningRunner;
import com.mnk.identipatia.provisioning.ProvisioningTarget;
import com.mnk.identipatia.provisioning.RuntimeGate;
import com.mnk.identipatia.provisioning.RuntimeDatabaseChecks;
import com.mnk.identipatia.provisioning.SchemaContract;
import org.springframework.mock.env.MockEnvironment;
import org.springframework.jdbc.datasource.DelegatingDataSource;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.DockerClientFactory;
import org.testcontainers.containers.wait.strategy.Wait;
import org.testcontainers.utility.DockerImageName;
import com.github.dockerjava.api.model.ExposedPort;
import com.github.dockerjava.api.model.HostConfig;
import com.github.dockerjava.api.model.PortBinding;
import com.github.dockerjava.api.model.Ports;
import com.github.dockerjava.api.exception.NotFoundException;
import org.flywaydb.core.Flyway;

import javax.sql.DataSource;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.SecureRandom;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.Map;
import java.util.Objects;

/**
 * E-only, operator-approved Testcontainers destination. Not a JUnit extension: callers must
 * close it, and no static initializer starts Docker. No file in the repository is an approval.
 */
public final class EIsolatedDatabase implements AutoCloseable {
    private static final String CONTROL = "d5_control";
    private static final String MIGRATOR = "d5_migrator";
    private static final String RUNTIME = "d5_runtime";
    private static final ObjectMapper JSON = new ObjectMapper().findAndRegisterModules()
            .enable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES)
            .enable(DeserializationFeature.FAIL_ON_MISSING_CREATOR_PROPERTIES)
            .enable(DeserializationFeature.FAIL_ON_NULL_CREATOR_PROPERTIES);
    private static final String CERT = "/tmp/d5-server.crt";
    private static final String KEY = "/tmp/d5-server.key";

    private final FixedPortPostgres container;
    private final String scenario;
    private final Path tlsDirectory;
    private final String runtimeUrl;
    private final String runtimePassword;
    private final Path openAuthorization;
    private final String openSha256;
    private final DataSource migrator;
    private final BootstrapManifest manifest;
    private final ProvisioningTarget target;
    private final ProvisioningRunner.Receipt receipt;
    private final boolean contractNegativesChecked;

    private EIsolatedDatabase(FixedPortPostgres container, String scenario, Path tlsDirectory, String runtimeUrl,
            String runtimePassword, Path openAuthorization, String openSha256,
            DataSource migrator, BootstrapManifest manifest,
            ProvisioningTarget target, ProvisioningRunner.Receipt receipt,
            boolean contractNegativesChecked) {
        this.container = container;
        this.scenario = scenario;
        this.tlsDirectory = tlsDirectory;
        this.runtimeUrl = runtimeUrl;
        this.runtimePassword = runtimePassword;
        this.openAuthorization = openAuthorization;
        this.openSha256 = openSha256;
        this.migrator = migrator;
        this.manifest = manifest;
        this.target = target;
        this.receipt = receipt;
        this.contractNegativesChecked = contractNegativesChecked;
    }

    public static EIsolatedDatabase open(String scenario) throws Exception {
        return open(scenario, false);
    }

    static EIsolatedDatabase openContract(String scenario) throws Exception {
        return open(scenario, true);
    }

    private static EIsolatedDatabase open(String scenario, boolean contractNegatives) throws Exception {
        EIntegralStopListener.requireNewDestination();
        if (scenario == null || !scenario.matches("[a-z0-9_]{1,32}"))
            throw new IllegalArgumentException("Scenario identifier required");
        int port = Integer.parseInt(required("IDENTIPAT_E_PORT"));
        if (port < 1024 || port > 65535) throw new IllegalArgumentException("Invalid E port");
        Path approvals = externalDirectory(required("IDENTIPAT_E_APPROVAL_DIR")).resolve(scenario);
        Path digests = externalDirectory(required("IDENTIPAT_E_DIGEST_DIR")).resolve(scenario);
        if (!Files.isDirectory(approvals)) throw new IllegalArgumentException("External E directory missing");
        if (!Files.isDirectory(digests) || approvals.startsWith(digests) || digests.startsWith(approvals))
            throw new IllegalArgumentException("E digest custody must be separate");
        approvals = externalDirectory(approvals.toString());
        digests = externalDirectory(digests.toString());

        String controlPassword = randomPassword();
        String migratorPassword = randomPassword();
        String runtimePassword = randomPassword();
        Path tlsDirectory = Files.createTempDirectory("identipat-d5-tls-");
        FixedPortPostgres container = new FixedPortPostgres(port, controlPassword);
        try {
            var maintenance = startMaintenance(container, port, controlPassword, tlsDirectory);
            Path rootCertificate = maintenance.certificate();
            DataSource control = maintenance.control();
            DbIdentity observed = maintenance.identity();
            // The operator approves the exact observation through a separate channel. The
            // process never computes an approval digest or fills target/manifest/open JSON.
            observation(approvals, "01-target-observation.json", Map.of(
                    "scenario", scenario, "host", container.getHost(), "port", port,
                    "serverAddress", observed.address(), "controlRole", CONTROL,
                    "migratorRole", MIGRATOR, "runtimeRole", RUNTIME));
            Approved<ProvisioningTarget> approvedTarget = approved(approvals, digests,
                    "target.json", "target.sha256", ProvisioningTarget.class);
            ProvisioningTarget target = approvedTarget.value();
            if (!"E_ISOLATED".equals(target.environment()) || !localHost(target.host())
                    || target.port() != port || !target.host().equals(container.getHost())
                    || !target.expectedServerAddress().equals(observed.address())
                    || !"postgres".equals(target.maintenanceDatabase())
                    || !CONTROL.equals(target.controlRole()) || !MIGRATOR.equals(target.migratorRole())
                    || !RUNTIME.equals(target.runtimeRole())
                    || !target.database().matches("d5_[a-z0-9_]{1,40}"))
                throw new IllegalStateException("Approved target differs from isolated container");
            try (Connection c = control.getConnection(); Statement s = c.createStatement()) {
                // Test-only roles; generated secrets never enter source, logs or observation.
                s.execute("CREATE ROLE " + ProvisioningTarget.identifier(MIGRATOR)
                        + " LOGIN PASSWORD '" + migratorPassword + "'");
                s.execute("CREATE ROLE " + ProvisioningTarget.identifier(RUNTIME)
                        + " LOGIN PASSWORD '" + runtimePassword + "'");
            }
            DataSource migrator = new DriverDataSource(jdbc(target.host(), port,
                    target.database(), rootCertificate), MIGRATOR, migratorPassword);
            ProvisioningRunner.Receipt receipt = new ProvisioningRunner(target, control, migrator).create();
            try (Connection c = migrator.getConnection()) {
                DbIdentity.read(c).require(target, MIGRATOR, receipt.oid());
                SchemaContract.requireMigrated(c, true);
            }
            observation(approvals, "02-provisioned-observation.json", Map.of(
                    "scenario", scenario, "operationId", receipt.operationId().toString(),
                    "database", receipt.database(), "oid", receipt.oid(), "address", receipt.address(),
                    "port", receipt.port(), "startedAt", receipt.startedAt().toString()));
            Approved<BootstrapManifest> approvedManifest = approved(approvals, digests,
                    "manifest.json", "manifest.sha256", BootstrapManifest.class);
            if (!approvedManifest.value().fixture())
                throw new IllegalArgumentException("E manifest must declare fixture=true");
            char[] adminSecret = externalSecret(approvals.resolve("admin-password.txt"));
            try {
                BootstrapRunner bootstrap = new BootstrapRunner(target, migrator,
                        TechnicalIdentityProvider.fromEnvironment(), Clock.systemUTC());
                if (contractNegatives) {
                    expectRejection(() -> bootstrap.apply(receipt, approvedManifest.value(),
                            approvedManifest.bytes(), "0".repeat(64), adminSecret.clone()));
                    try (Connection c = migrator.getConnection()) {
                        SchemaContract.requireMigrated(c, true);
                    }
                    try (Connection c = migrator.getConnection(); Statement s = c.createStatement()) {
                        DbIdentity.read(c).require(target, MIGRATOR, receipt.oid());
                        s.execute("""
                                CREATE FUNCTION "USR_IDENTIPAT_IA".d5_reject_partial_bootstrap()
                                RETURNS trigger LANGUAGE plpgsql AS $$ BEGIN
                                  RAISE EXCEPTION 'synthetic partial bootstrap failure';
                                END $$
                                """);
                        s.execute("""
                                CREATE TRIGGER d5_reject_partial_bootstrap
                                BEFORE INSERT ON "USR_IDENTIPAT_IA"."TC_GUIA_PROTECCION"
                                FOR EACH ROW EXECUTE FUNCTION
                                "USR_IDENTIPAT_IA".d5_reject_partial_bootstrap()
                                """);
                    }
                    try {
                        expectRejectionContaining(() -> bootstrap.apply(receipt,
                                approvedManifest.value(), approvedManifest.bytes(),
                                approvedManifest.sha256(), adminSecret.clone()),
                                "synthetic partial bootstrap failure");
                        try (Connection c = migrator.getConnection()) {
                            SchemaContract.requireMigrated(c, true);
                        }
                    } finally {
                        try (Connection c = migrator.getConnection(); Statement s = c.createStatement()) {
                            DbIdentity.read(c).require(target, MIGRATOR, receipt.oid());
                            s.execute("DROP TRIGGER IF EXISTS d5_reject_partial_bootstrap ON "
                                    + "\"USR_IDENTIPAT_IA\".\"TC_GUIA_PROTECCION\"");
                            s.execute("DROP FUNCTION IF EXISTS "
                                    + "\"USR_IDENTIPAT_IA\".d5_reject_partial_bootstrap()");
                        }
                    }
                }
                if (!bootstrap.apply(receipt, approvedManifest.value(), approvedManifest.bytes(),
                        approvedManifest.sha256(), adminSecret.clone()))
                    throw new IllegalStateException("Fresh E destination was already bootstrapped");
                String reportSequenceBeforeNoOp;
                String userSequenceBeforeNoOp;
                try (Connection c = migrator.getConnection()) {
                    DbIdentity.read(c).require(target, MIGRATOR, receipt.oid());
                    reportSequenceBeforeNoOp = sequenceState(c,
                            "\"USR_IDENTIPAT_IA\".\"SEQ_TG_AVISO_REP_NU_VERSION\"");
                    userSequenceBeforeNoOp = sequenceState(c,
                            "\"USR_IDENTIPAT_IA\".\"SEQ_TM_USUARIO_NU_ID_USUARIO\"");
                }
                if (bootstrap.apply(receipt, approvedManifest.value(), approvedManifest.bytes(),
                        approvedManifest.sha256(), adminSecret.clone()))
                    throw new IllegalStateException("Identical E bootstrap was not a no-op");
                try (Connection c = migrator.getConnection()) {
                    DbIdentity.read(c).require(target, MIGRATOR, receipt.oid());
                    if (!reportSequenceBeforeNoOp.equals(sequenceState(c,
                            "\"USR_IDENTIPAT_IA\".\"SEQ_TG_AVISO_REP_NU_VERSION\""))
                            || !userSequenceBeforeNoOp.equals(sequenceState(c,
                            "\"USR_IDENTIPAT_IA\".\"SEQ_TM_USUARIO_NU_ID_USUARIO\"")))
                        throw new IllegalStateException("E bootstrap no-op consumed a sequence");
                }
                if (contractNegatives) {
                    char[] wrong = randomPassword().toCharArray();
                    try {
                        expectRejection(() -> bootstrap.apply(receipt, approvedManifest.value(),
                                approvedManifest.bytes(), approvedManifest.sha256(), wrong));
                    } finally {
                        java.util.Arrays.fill(wrong, '\0');
                    }
                    try (Connection c = migrator.getConnection()) {
                        RuntimeDatabaseChecks.requireContent(c);
                    }
                }
                PrivilegePlan privileges = new PrivilegePlan(target, migrator);
                privileges.prepare(receipt);
                if (contractNegatives) {
                    try (Connection c = migrator.getConnection()) {
                        if (runtimeCanConnect(c, target.database()))
                            throw new IllegalStateException("Runtime CONNECT opened before authorization");
                    }
                }
                observation(approvals, "03-open-observation.json", Map.of(
                        "scenario", scenario, "operationId", receipt.operationId().toString(),
                        "database", receipt.database(), "oid", receipt.oid(), "address", receipt.address(),
                        "port", receipt.port(), "manifestSha256", approvedManifest.sha256()));
                Approved<PrivilegePlan.OpenAuthorization> approvedOpen = approved(approvals, digests,
                        "open.json", "open.sha256", PrivilegePlan.OpenAuthorization.class);
                if (contractNegatives) {
                    var valid = approvedOpen.value();
                    var wrongOid = new PrivilegePlan.OpenAuthorization(valid.operationId(),
                            valid.environment(), valid.database(), valid.oid() + 1,
                            valid.address(), valid.port(), valid.runtimeRole(),
                            valid.bootstrapManifestSha256(), valid.approvalReference());
                    expectRejection(() -> privileges.open(receipt, wrongOid,
                            approvedManifest.value(), approvedManifest.bytes(),
                            approvedManifest.sha256(), adminSecret.clone()));
                    try (Connection c = migrator.getConnection()) {
                        if (runtimeCanConnect(c, target.database()))
                            throw new IllegalStateException("Failed opening granted CONNECT");
                    }
                }
                privileges.open(receipt, approvedOpen.value(), approvedManifest.value(),
                        approvedManifest.bytes(), approvedManifest.sha256(), adminSecret.clone());
                String runtimeUrl = jdbc(target.host(), port, target.database(), rootCertificate);
                try (Connection c = new DriverDataSource(runtimeUrl, RUNTIME, runtimePassword).getConnection()) {
                    DbIdentity.read(c).require(target, RUNTIME, receipt.oid());
                }
                MockEnvironment gateEnvironment = new MockEnvironment()
                        .withProperty("IDENTIPAT_OPEN_AUTH_PATH", approvals.resolve("open.json").toString())
                        .withProperty("IDENTIPAT_OPEN_AUTH_SHA256", approvedOpen.sha256())
                        .withProperty("IDENTIPAT_ENV", "E_ISOLATED")
                        .withProperty("spring.datasource.driver-class-name", "org.postgresql.Driver")
                        .withProperty("spring.datasource.url", runtimeUrl)
                        .withProperty("spring.datasource.username", RUNTIME)
                        .withProperty("spring.datasource.password", runtimePassword);
                RuntimeGate.requireReady(gateEnvironment);
                EIntegralStopListener.authorized(scenario);
                return new EIsolatedDatabase(container, scenario, tlsDirectory, runtimeUrl,
                        runtimePassword, approvals.resolve("open.json"), approvedOpen.sha256(),
                        migrator, approvedManifest.value(), target, receipt, contractNegatives);
            } finally {
                java.util.Arrays.fill(adminSecret, '\0');
            }
        } catch (Exception failure) {
            container.stop();
            deleteTls(tlsDirectory);
            throw failure;
        }
    }

    /** Pericial V17 staging only; the production runner deliberately remains fixed at V18. */
    public static StagedV17 stageV17(String scenario) throws Exception {
        if (scenario == null || !(scenario.matches("e02_[a-z0-9_]{1,27}")
                || scenario.matches("pilot_p0[1-4]")))
            throw new IllegalArgumentException("E02 scenario identifier required");
        var staged = stageBeforeV18(scenario, false);
        try {
            DataSource bound = new BoundFlywayDataSource(staged.migrator(), staged.target(),
                    staged.oid(), staged.startedAt().toString());
            Flyway flyway = stagedFlyway(bound, "17");
            MigrationIntegrity.require(flyway.info().all());
            flyway.migrate();
            flyway.validate();
            try (Connection c = staged.migrator().getConnection(); Statement s = c.createStatement();
                 ResultSet rows = s.executeQuery("SELECT count(*) FROM public.flyway_schema_history "
                         + "WHERE success AND version ~ '^([1-9]|1[0-7])$'")) {
                DbIdentity.read(c).require(staged.target(), MIGRATOR, staged.oid());
                rows.next();
                if (rows.getLong(1) != 17)
                    throw new IllegalStateException("E02 V17 history incomplete");
            }
            return new StagedV17(staged.container(), staged.tlsDirectory(), staged.target(), staged.migrator(),
                    staged.control(), staged.oid(), staged.startedAt());
        } catch (Exception failure) {
            staged.container().stop();
            deleteTls(staged.tlsDirectory());
            throw failure;
        }
    }

    private record StagedTarget(FixedPortPostgres container, Path tlsDirectory, ProvisioningTarget target,
                                DataSource migrator, DataSource control, long oid, Instant startedAt) {}

    private static StagedTarget stageBeforeV18(String scenario, boolean historical) throws Exception {
        EIntegralStopListener.requireNewDestination();
        int port = Integer.parseInt(required("IDENTIPAT_E_PORT"));
        if (port < 1024 || port > 65535) throw new IllegalArgumentException("Invalid E port");
        Path approvals = externalDirectory(required("IDENTIPAT_E_APPROVAL_DIR")).resolve(scenario);
        Path digests = externalDirectory(required("IDENTIPAT_E_DIGEST_DIR")).resolve(scenario);
        if (!Files.isDirectory(approvals) || !Files.isDirectory(digests))
            throw new IllegalArgumentException("External E02 approval directories required");
        approvals = externalDirectory(approvals.toString());
        digests = externalDirectory(digests.toString());
        if (approvals.startsWith(digests) || digests.startsWith(approvals))
            throw new IllegalArgumentException("E02 digest custody must be separate");
        String controlPassword = randomPassword();
        String migratorPassword = randomPassword();
        String runtimePassword = randomPassword();
        Path tlsDirectory = Files.createTempDirectory("identipat-d5-e02-tls-");
        FixedPortPostgres container = new FixedPortPostgres(port, controlPassword);
        try {
            var maintenance = startMaintenance(container, port, controlPassword, tlsDirectory);
            Path certificate = maintenance.certificate();
            DataSource control = maintenance.control();
            DbIdentity observed = maintenance.identity();
            observation(approvals, "01-target-observation.json", Map.of(
                    "scenario", scenario, "host", container.getHost(), "port", port,
                    "serverAddress", observed.address(), "controlRole", CONTROL,
                    "migratorRole", MIGRATOR, "runtimeRole", RUNTIME));
            ProvisioningTarget target = approved(approvals, digests,
                    "target.json", "target.sha256", ProvisioningTarget.class).value();
            if (!"E_ISOLATED".equals(target.environment()) || !localHost(target.host())
                    || target.port() != port || !target.host().equals(container.getHost())
                    || !target.expectedServerAddress().equals(observed.address())
                    || !"postgres".equals(target.maintenanceDatabase())
                    || !CONTROL.equals(target.controlRole()) || !MIGRATOR.equals(target.migratorRole())
                    || !RUNTIME.equals(target.runtimeRole())
                    || !target.database().matches("d5_[a-z0-9_]{1,40}")
                    || (historical && !("d5_" + scenario).equals(target.database())))
                throw new IllegalStateException("Approved pre-V18 target differs");
            long expectedOid = 0;
            try (Connection c = control.getConnection(); Statement s = c.createStatement()) {
                if (historical) {
                    DbIdentity current = DbIdentity.read(c);
                    if (!observed.database().equals(current.database()) || observed.oid() != current.oid()
                            || !observed.address().equals(current.address()) || observed.port() != current.port()
                            || !CONTROL.equals(current.user()) || !current.directRole() || current.recovery()
                            || observed.serverVersion() != current.serverVersion()) {
                        throw new IllegalStateException("Historical maintenance identity differs");
                    }
                }
                s.execute("CREATE ROLE " + ProvisioningTarget.identifier(MIGRATOR)
                        + " LOGIN PASSWORD '" + migratorPassword + "'");
                s.execute("CREATE ROLE " + ProvisioningTarget.identifier(RUNTIME)
                        + " LOGIN PASSWORD '" + runtimePassword + "'");
                try (PreparedStatement lock = c.prepareStatement(
                        "SELECT pg_advisory_lock(hashtextextended(?, 0))")) {
                    lock.setString(1, target.database()); lock.execute();
                }
                try {
                    try (PreparedStatement exists = c.prepareStatement(
                            "SELECT count(*) FROM pg_database WHERE datname=?")) {
                        exists.setString(1, target.database());
                        try (ResultSet rows = exists.executeQuery()) {
                            rows.next();
                            if (rows.getLong(1) != 0)
                                throw new IllegalStateException("E02 destination already exists");
                        }
                    }
                    String db = ProvisioningTarget.identifier(target.database());
                    s.execute("CREATE DATABASE " + db + " WITH TEMPLATE template0 OWNER "
                            + ProvisioningTarget.identifier(MIGRATOR) + " ALLOW_CONNECTIONS false");
                    s.execute("REVOKE ALL ON DATABASE " + db + " FROM PUBLIC");
                    s.execute("GRANT CONNECT ON DATABASE " + db + " TO "
                            + ProvisioningTarget.identifier(MIGRATOR));
                    s.execute("ALTER DATABASE " + db + " WITH ALLOW_CONNECTIONS true");
                    if (historical) {
                        try (PreparedStatement query = c.prepareStatement(
                                "SELECT oid FROM pg_database WHERE datname=? AND datdba=(SELECT oid FROM pg_roles WHERE rolname=?)")) {
                            query.setString(1, target.database());
                            query.setString(2, MIGRATOR);
                            try (ResultSet rows = query.executeQuery()) {
                                if (!rows.next() || (expectedOid = rows.getLong(1)) <= 0)
                                    throw new IllegalStateException("Historical destination OID or owner missing");
                            }
                        }
                    }
                } finally {
                    try (PreparedStatement unlock = c.prepareStatement(
                            "SELECT pg_advisory_unlock(hashtextextended(?, 0))")) {
                        unlock.setString(1, target.database()); unlock.execute();
                    }
                }
            }
            DataSource migrator = new DriverDataSource(jdbc(target.host(), port,
                    target.database(), certificate), MIGRATOR, migratorPassword);
            long oid;
            Instant startedAt;
            try (Connection c = migrator.getConnection()) {
                DbIdentity identity = DbIdentity.read(c);
                oid = identity.oid();
                identity.require(target, MIGRATOR, historical ? expectedOid : oid);
                SchemaContract.requireFresh(c);
                startedAt = identity.databaseTime();
            }
            return new StagedTarget(container, tlsDirectory, target, migrator, control, oid, startedAt);
        } catch (Exception failure) {
            container.stop();
            deleteTls(tlsDirectory);
            throw failure;
        }
    }

    static HistoricalTarget openHistorical(String scenario) throws Exception {
        EIntegralStopListener.requireScopeExpiry(Instant.now(), System.getProperty("identipat.e.scope.expiresUtc"));
        if (!Boolean.getBoolean(EIntegralStopListener.ENABLED))
            throw new IllegalStateException("Historical E requires the supervised stop gate");
        var staged = stageBeforeV18(scenario, true);
        return new HistoricalTarget(staged);
    }

    static final class HistoricalTarget implements AutoCloseable {
        private final StagedTarget staged;
        private final DataSource verified;

        private HistoricalTarget(StagedTarget staged) {
            this.staged = staged;
            verified = new DelegatingDataSource(staged.migrator()) {
                @Override public Connection getConnection() throws SQLException {
                    EIntegralStopListener.requireDestinationStart();
                    Connection connection = super.getConnection();
                    try {
                        DbIdentity.read(connection).require(staged.target(), MIGRATOR, staged.oid());
                        return connection;
                    } catch (SQLException | RuntimeException failure) {
                        try { connection.close(); } catch (SQLException close) { failure.addSuppressed(close); }
                        throw failure;
                    }
                }
            };
        }

        DataSource dataSource() { return verified; }

        void recordHistory(String scenario, java.util.List<Integer> versions) throws Exception {
            EIntegralStopListener.requireDestinationStart();
            Path directory = externalDirectory(required("IDENTIPAT_E_APPROVAL_DIR")).resolve(scenario);
            observation(directory, "historical-result.json", Map.of(
                    "scenario", scenario, "database", staged.target().database(),
                    "operationId", staged.target().operationId().toString(), "oid", staged.oid(),
                    "containerId", staged.container().getContainerId(), "versions", versions));
        }

        @Override public void close() { stopAndVerifyCleanup(staged.container(), staged.tlsDirectory()); }
    }

    private static Flyway stagedFlyway(DataSource source, String version) {
        return ProvisioningRunner.flywayOptions().target(version).dataSource(source).load();
    }

    public static final class StagedV17 implements AutoCloseable {
        private final FixedPortPostgres container;
        private final Path tlsDirectory;
        private final ProvisioningTarget target;
        private final DataSource migrator;
        private final DataSource control;
        private final long oid;
        private final Instant startedAt;

        private StagedV17(FixedPortPostgres container, Path tlsDirectory, ProvisioningTarget target,
                DataSource migrator, DataSource control, long oid, Instant startedAt) {
            this.container = container; this.tlsDirectory = tlsDirectory; this.target = target;
            this.migrator = migrator; this.control = control; this.oid = oid; this.startedAt = startedAt;
        }

        public Connection migratorConnection() throws SQLException {
            Connection c = migrator.getConnection();
            try {
                DbIdentity.read(c).require(target, MIGRATOR, oid);
                return c;
            } catch (SQLException failure) {
                c.close(); throw failure;
            }
        }

        public Connection controlConnection() throws SQLException { return control.getConnection(); }
        public ProvisioningTarget target() { return target; }

        public void attemptV18(boolean bind, String overrideGuc, String overrideValue) throws Exception {
            DataSource source = bind ? new BoundFlywayDataSource(
                    migrator, target, oid, startedAt.toString()) : migrator;
            if (overrideGuc != null) source = new GucOverrideDataSource(source, overrideGuc, overrideValue);
            Flyway flyway = stagedFlyway(source, "18");
            MigrationIntegrity.require(flyway.info().all());
            flyway.migrate();
        }

        public void attemptV18Pilot(String applicationPrefix, boolean sessionLock,
                String overrideGuc, String overrideValue) throws Exception {
            if (!target.database().matches("d5_pilot_p0[1-4]")
                    || !applicationPrefix.matches("pilot_p0[1-4]"))
                throw new IllegalArgumentException("Pilot destination required");
            DataSource tagged = new PilotTaggedDataSource(migrator, applicationPrefix);
            DataSource source = new BoundFlywayDataSource(tagged, target, oid, startedAt.toString());
            if (overrideGuc != null) source = new GucOverrideDataSource(source, overrideGuc, overrideValue);
            var options = ProvisioningRunner.flywayOptions();
            if (!sessionLock) {
                options.configuration(Map.of("flyway.postgresql.transactional.lock", "true"));
            }
            Flyway flyway = options.dataSource(source).load();
            MigrationIntegrity.require(flyway.info().all());
            flyway.migrate();
            flyway.validate();
        }

        public long successfulHistoryCount() throws SQLException {
            try (Connection c = migrator.getConnection(); Statement s = c.createStatement();
                 ResultSet rs = s.executeQuery("SELECT count(*) FROM public.flyway_schema_history WHERE success")) {
                DbIdentity.read(c).require(target, MIGRATOR, oid);
                rs.next(); return rs.getLong(1);
            }
        }

        public DataSource controlDataSource() { return control; }

        public void attemptV18Against(ProvisioningTarget claimedTarget) throws Exception {
            DataSource source = new BoundFlywayDataSource(
                    migrator, claimedTarget, oid, startedAt.toString());
            Flyway flyway = stagedFlyway(source, "18");
            MigrationIntegrity.require(flyway.info().all());
            flyway.migrate();
        }

        @Override public void close() {
            stopAndVerifyCleanup(container, tlsDirectory);
        }
    }

    private static final class PilotTaggedDataSource extends DelegatingDataSource {
        private static final java.util.concurrent.atomic.AtomicInteger NEXT = new java.util.concurrent.atomic.AtomicInteger();
        private final String prefix;
        private PilotTaggedDataSource(DataSource source, String prefix) { super(source); this.prefix = prefix; }
        @Override public Connection getConnection() throws SQLException {
            Connection c = super.getConnection();
            String name = prefix + "_" + NEXT.incrementAndGet();
            try (PreparedStatement p = c.prepareStatement(
                    "SELECT pg_catalog.set_config('application_name', ?, false), pg_backend_pid()")) {
                p.setString(1, name);
                try (ResultSet rows = p.executeQuery()) {
                    rows.next();
                    String line = "{\"application_name\":\"" + name + "\",\"pid\":" + rows.getInt(2) + "}\n";
                    Path path = Path.of(required("IDENTIPAT_E_PILOT_EVIDENCE"));
                    synchronized (PilotTaggedDataSource.class) {
                        Files.writeString(path, line, StandardCharsets.UTF_8,
                                java.nio.file.StandardOpenOption.CREATE,
                                java.nio.file.StandardOpenOption.APPEND);
                    }
                }
                return c;
            } catch (Exception failure) {
                c.close();
                if (failure instanceof SQLException sql) throw sql;
                throw new SQLException("Pilot connection tagging failed", failure);
            }
        }
    }

    private static final class GucOverrideDataSource extends DelegatingDataSource {
        private final String key;
        private final String value;
        private GucOverrideDataSource(DataSource source, String key, String value) {
            super(source); this.key = key; this.value = value;
        }
        @Override public Connection getConnection() throws SQLException {
            Connection c = super.getConnection();
            try (PreparedStatement p = c.prepareStatement("SELECT pg_catalog.set_config(?, ?, false)")) {
                p.setString(1, key); p.setString(2, value); p.execute();
                return c;
            } catch (SQLException failure) {
                c.close(); throw failure;
            }
        }
    }

    public String runtimeUrl() { return runtimeUrl; }
    public String runtimeUsername() { return RUNTIME; }
    public String runtimePassword() { return runtimePassword; }
    public ProvisioningTarget target() { return target; }
    public ProvisioningRunner.Receipt receipt() { return receipt; }
    public BootstrapManifest manifest() { return manifest; }
    boolean contractNegativesChecked() { return contractNegativesChecked; }
    DataSource migratorDataSource() { return migrator; }
    Connection migratorConnection() throws SQLException { return migrator.getConnection(); }
    public Connection runtimeConnection() throws SQLException {
        return new DriverDataSource(runtimeUrl, RUNTIME, runtimePassword).getConnection();
    }

    public void register(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", this::runtimeUrl);
        registry.add("spring.datasource.username", this::runtimeUsername);
        registry.add("spring.datasource.password", this::runtimePassword);
        registry.add("IDENTIPAT_OPEN_AUTH_PATH", () -> openAuthorization.toString());
        registry.add("IDENTIPAT_OPEN_AUTH_SHA256", () -> openSha256);
        registry.add("IDENTIPAT_ENV", () -> "E_ISOLATED");
    }

    MockEnvironment approvedGateEnvironment() {
        return new MockEnvironment()
                .withProperty("IDENTIPAT_OPEN_AUTH_PATH", openAuthorization.toString())
                .withProperty("IDENTIPAT_OPEN_AUTH_SHA256", openSha256)
                .withProperty("IDENTIPAT_ENV", "E_ISOLATED")
                .withProperty("spring.datasource.driver-class-name", "org.postgresql.Driver")
                .withProperty("spring.datasource.url", runtimeUrl)
                .withProperty("spring.datasource.username", RUNTIME)
                .withProperty("spring.datasource.password", runtimePassword);
    }

    @Override public void close() {
        stopAndVerifyCleanup(container, tlsDirectory);
        EIntegralStopListener.cleanedUp(scenario);
    }

    private static void stopAndVerifyCleanup(FixedPortPostgres container, Path tlsDirectory) {
        String containerId = container.getContainerId();
        container.stop();
        deleteTls(tlsDirectory);
        if (Boolean.getBoolean(EIntegralStopListener.ENABLED)) {
            if (containerId == null || !Files.notExists(tlsDirectory)) {
                throw new IllegalStateException("E destination or TLS cleanup could not be verified");
            }
            try {
                DockerClientFactory.instance().client().inspectContainerCmd(containerId).exec();
                throw new IllegalStateException("E destination is still present after cleanup");
            } catch (NotFoundException removed) { /* Docker confirmed removal of this container. */ }
        }
    }

    private record Maintenance(Path certificate, DataSource control, DbIdentity identity) {}

    private static Maintenance startMaintenance(FixedPortPostgres container, int port,
            String controlPassword, Path tlsDirectory) throws Exception {
        EIntegralStopListener.requireDestinationStart();
        container.start();
        if (container.getMappedPort(port) != port || !localHost(container.getHost()))
            throw new IllegalStateException("Testcontainers endpoint is not local and exact");
        Path certificate = tlsDirectory.resolve("root.crt");
        container.copyFileFromContainer(CERT, certificate.toString());
        String url = jdbc(container.getHost(), port, "postgres", certificate);
        // Only the initial login is retryable. Identity is checked once, on that verified TLS connection.
        try (Connection connection = EPostgresReadiness.connect(timeout ->
                new DriverDataSource(url + "&loginTimeout=" + (timeout.toMillis() / 1000.0)
                        + "&connectTimeout=2&socketTimeout=2", CONTROL, controlPassword).getConnection())) {
            DbIdentity observed = DbIdentity.read(connection);
            if (!"postgres".equals(observed.database()) || !CONTROL.equals(observed.user())
                    || observed.port() != port || observed.serverVersion() < 160000
                    || observed.serverVersion() >= 170000 || observed.recovery()
                    || !observed.directRole())
                throw new IllegalStateException("Isolated maintenance identity differs");
            return new Maintenance(certificate, new DriverDataSource(url, CONTROL, controlPassword), observed);
        }
    }

    private static String jdbc(String host, int port, String database, Path certificate) {
        return "jdbc:postgresql://" + host + ":" + port + "/" + database
                + "?sslmode=verify-full&targetServerType=primary&sslrootcert="
                + URLEncoder.encode(certificate.toAbsolutePath().toString(), StandardCharsets.UTF_8);
    }

    private static boolean localHost(String host) {
        return "localhost".equals(host) || "127.0.0.1".equals(host);
    }

    private static String required(String key) {
        String value = System.getenv(key);
        if (value == null || value.isBlank()) throw new IllegalStateException("Missing external E input: " + key);
        return value;
    }

    private static Path externalDirectory(String value) throws Exception {
        Path directory = Path.of(value).toRealPath();
        Path workspace = repositoryRoot();
        if (directory.startsWith(workspace) || workspace.startsWith(directory))
            throw new IllegalArgumentException("E approvals must be outside the repository");
        return directory;
    }

    private static char[] externalSecret(Path path) throws Exception {
        waitFor(path);
        requireExternalFile(path);
        String secret = Files.readString(path, StandardCharsets.UTF_8).strip();
        if (secret.length() < 12) throw new IllegalArgumentException("External ADMIN secret required");
        return secret.toCharArray();
    }

    private static <T> Approved<T> approved(Path directory, Path digestDirectory, String file, String digestFile,
            Class<T> type) throws Exception {
        Path document = directory.resolve(file);
        Path digest = digestDirectory.resolve(digestFile);
        waitFor(document);
        waitFor(digest);
        requireExternalFile(document);
        requireExternalFile(digest);
        byte[] raw = Files.readAllBytes(document);
        String expected = Files.readString(digest, StandardCharsets.US_ASCII).strip().toLowerCase();
        if (!expected.matches("[0-9a-f]{64}") || !BootstrapManifest.sha(raw).equals(expected))
            throw new IllegalArgumentException("External E approval digest mismatch: " + file);
        return new Approved<>(JSON.readValue(raw, type), raw, expected);
    }

    private static void waitFor(Path path) throws Exception {
        Instant deadline = Instant.now().plus(Duration.ofMinutes(5));
        while (!Files.isRegularFile(path)) {
            if (Instant.now().isAfter(deadline))
                throw new IllegalStateException("External E file not supplied: " + path.getFileName());
            Thread.sleep(250);
        }
    }

    private static void requireExternalFile(Path path) throws Exception {
        Path workspace = repositoryRoot();
        Path actual = path.toRealPath();
        if (Files.isSymbolicLink(path) || actual.startsWith(workspace) || workspace.startsWith(actual))
            throw new IllegalArgumentException("E input must be a regular external file");
    }

    private static Path repositoryRoot() throws Exception {
        Path current = Path.of(Objects.requireNonNull(System.getProperty("user.dir"))).toRealPath();
        for (Path path = current; path != null; path = path.getParent()) {
            if (Files.isDirectory(path.resolve(".git"))) return path;
        }
        return current;
    }

    private static void observation(Path directory, String file, Map<String, ?> values) throws Exception {
        Files.write(directory.resolve(file), JSON.writeValueAsBytes(values),
                java.nio.file.StandardOpenOption.CREATE_NEW);
    }

    private static String randomPassword() {
        byte[] random = new byte[32];
        new SecureRandom().nextBytes(random);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(random);
    }

    private static String sequenceState(Connection c, String sequence) throws SQLException {
        try (Statement s = c.createStatement();
             ResultSet rows = s.executeQuery("SELECT last_value, is_called FROM " + sequence)) {
            if (!rows.next()) throw new SQLException("Missing E sequence " + sequence);
            return rows.getLong(1) + ":" + rows.getBoolean(2);
        }
    }

    private static boolean runtimeCanConnect(Connection c, String database) throws SQLException {
        try (PreparedStatement p = c.prepareStatement(
                "SELECT has_database_privilege(?, ?, 'CONNECT')")) {
            p.setString(1, RUNTIME); p.setString(2, database);
            try (ResultSet rows = p.executeQuery()) {
                rows.next(); return rows.getBoolean(1);
            }
        }
    }

    private static void expectRejection(CheckedAction action) throws Exception {
        try {
            action.run();
        } catch (Exception expected) {
            return;
        }
        throw new IllegalStateException("D.4 negative contract unexpectedly succeeded");
    }

    private static void expectRejectionContaining(CheckedAction action, String marker) throws Exception {
        try {
            action.run();
        } catch (Exception expected) {
            if (expected.getMessage() != null && expected.getMessage().contains(marker)) return;
            throw expected;
        }
        throw new IllegalStateException("Expected isolated failure did not occur");
    }

    @FunctionalInterface private interface CheckedAction { void run() throws Exception; }

    private static void deleteTls(Path directory) {
        try {
            Files.deleteIfExists(directory.resolve("root.crt"));
            Files.deleteIfExists(directory);
        } catch (Exception ignored) { /* Testcontainers destination is already stopped. */ }
    }

    private record Approved<T>(T value, byte[] bytes, String sha256) {}

    private static final class FixedPortPostgres extends GenericContainer<FixedPortPostgres> {
        FixedPortPostgres(int port, String controlPassword) {
            super(DockerImageName.parse("postgres:16"));
            withExposedPorts(port);
            withCreateContainerCmdModifier(command -> {
                HostConfig host = command.getHostConfig() == null
                        ? HostConfig.newHostConfig() : command.getHostConfig();
                command.withHostConfig(host.withPortBindings(new PortBinding(
                        Ports.Binding.bindIpAndPort("127.0.0.1", port), ExposedPort.tcp(port))));
            });
            withEnv("POSTGRES_USER", CONTROL);
            withEnv("POSTGRES_PASSWORD", controlPassword);
            withEnv("POSTGRES_DB", "postgres");
            withEnv("PGPORT", Integer.toString(port));
            String script = "openssl req -x509 -newkey rsa:2048 -sha256 -nodes -days 1 "
                    + "-keyout " + KEY + " -out " + CERT + " -subj /CN=localhost "
                    + "-addext 'subjectAltName=DNS:localhost,IP:127.0.0.1' >/dev/null 2>&1 "
                    + "&& chown postgres:postgres " + KEY + " " + CERT
                    + " && chmod 600 " + KEY
                    + " && exec docker-entrypoint.sh postgres -p " + port
                    + " -c ssl=on -c ssl_cert_file=" + CERT + " -c ssl_key_file=" + KEY;
            withCommand("bash", "-ec", script);
            withStartupAttempts(1);
            waitingFor(Wait.forListeningPort().withStartupTimeout(Duration.ofMinutes(2)));
        }
    }
}
