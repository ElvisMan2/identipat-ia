import com.mnk.identipatia.provisioning.DbIdentity;
import com.mnk.identipatia.provisioning.RuntimeGate;
import com.mnk.identipatia.provisioning.SchemaContract;
import org.springframework.core.env.StandardEnvironment;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;

/** Local setup checks only. The provisioning CLI performs all database and ACL changes. */
class DevV18SetupProbe {
    private static final String DB = "identipat_dev_v18";
    private static final String RUNTIME = "identipat_v18_runtime";
    private static final String OWNER = "identipat_v18_owner";
    private static final String CONTROL = "identipat_v18_control";
    private static final String ADDRESS = "172.30.84.10/32";

    public static void main(String[] args) {
        try {
            run(args);
        } catch (Exception failure) {
            // Driver errors may include credentials or SQL. Only report the operation and SQLSTATE.
            String state = failure instanceof SQLException sql ? sql.getSQLState() : null;
            System.err.println("DEV JDBC probe failed: " + args[0] + (state == null ? "" : " (" + state + ")"));
            System.exit(1);
        }
    }

    private static void run(String[] args) throws SQLException {
        String phase = args[0];
        String database = switch (phase) {
            case "maintenance", "roles" -> "postgres";
            case "migrated", "seeded", "runtime" -> DB;
            default -> throw new IllegalArgumentException("Unexpected probe");
        };
        String role = switch (phase) {
            case "maintenance", "roles" -> CONTROL;
            case "runtime" -> RUNTIME;
            default -> OWNER;
        };
        String url = "jdbc:postgresql://127.0.0.1:55434/" + database
                + "?sslmode=verify-full&targetServerType=primary&connectTimeout=5&socketTimeout=15";
        try (Connection connection = DriverManager.getConnection(url, role, System.getenv("DB_PASSWORD"))) {
            connection.setReadOnly(true);
            DbIdentity identity = DbIdentity.read(connection);
            require(identity.database().equals(database) && identity.user().equals(role) && identity.directRole()
                    && identity.address().equals(ADDRESS) && identity.port() == 55434 && !identity.recovery()
                    && identity.serverVersion() >= 160000 && identity.serverVersion() < 170000,
                    "Unexpected TCP identity");
            require(count(connection, "SELECT count(*) FROM pg_stat_ssl WHERE pid=pg_backend_pid() AND ssl") == 1,
                    "TLS required");
            if (database.equals("postgres")) {
                require(count(connection, "SELECT count(*) FROM pg_roles WHERE rolname='" + CONTROL + "' AND rolsuper") == 1,
                        "Control role");
                require(count(connection, "SELECT count(*) FROM pg_database WHERE datname='" + DB + "'") == 0,
                        "Destination already exists");
                long safeRoles = count(connection, """
                        SELECT count(*) FROM pg_roles r
                        WHERE rolname IN ('identipat_v18_owner','identipat_v18_runtime')
                            AND rolcanlogin AND NOT (rolsuper OR rolcreatedb OR rolcreaterole
                                OR rolreplication OR rolinherit OR rolbypassrls)
                            AND NOT EXISTS (SELECT 1 FROM pg_auth_members m WHERE m.member=r.oid)
                        """);
                long existing = count(connection, "SELECT count(*) FROM pg_roles WHERE rolname IN ('"
                        + OWNER + "','" + RUNTIME + "')");
                long expected = phase.equals("roles") ? 2 : 0;
                require(safeRoles == expected && existing == expected, "Role identity differs");
            } else {
                require(identity.oid() == Long.parseLong(args[1]), "Receipt OID differs");
                boolean opened = phase.equals("runtime");
                require(count(connection, "SELECT CASE WHEN has_database_privilege('" + RUNTIME
                        + "',current_database(),'CONNECT') THEN 1 ELSE 0 END") == (opened ? 1 : 0), "CONNECT differs");
                if (phase.equals("migrated")) {
                    SchemaContract.requireMigrated(connection, true);
                    require(count(connection, """
                            SELECT last_value + CASE WHEN is_called THEN 1 ELSE 0 END
                            FROM "USR_IDENTIPAT_IA"."SEQ_TG_AVISO_REP_NU_VERSION"
                            """) == 3, "Disclaimer sequence differs");
                }
                if (phase.equals("seeded")) {
                    // bootstrap and open check the exact rows, hashes and audit fields against the manifest.
                    require(count(connection, """
                            SELECT (SELECT count(*) FROM "USR_IDENTIPAT_IA"."TC_GUIA_PROTECCION")
                                 + (SELECT count(*) FROM "USR_IDENTIPAT_IA"."TG_CONTADOR_VERSION_GUIA")
                                 + (SELECT count(*) FROM "USR_IDENTIPAT_IA"."TG_AVISO_REPORTE")
                                 + (SELECT count(*) FROM "USR_IDENTIPAT_IA"."TH_DOCUMENTO_LEGAL")
                                 + (SELECT count(*) FROM "USR_IDENTIPAT_IA"."TG_DOCUMENTO_LEGAL")
                                 + (SELECT count(*) FROM "USR_IDENTIPAT_IA"."TM_USUARIO")
                            """) == 18, "Seed count differs");
                }
            }
        }
        if (phase.equals("runtime")) {
            // Direct gate check without creating a Spring application context or starting the backend.
            RuntimeGate.requireReady(new StandardEnvironment());
        }
        System.out.println(ADDRESS);
    }

    private static long count(Connection connection, String query) throws SQLException {
        try (var statement = connection.createStatement(); var rows = statement.executeQuery(query)) {
            if (!rows.next()) throw new SQLException("Missing observation");
            return rows.getLong(1);
        }
    }

    private static void require(boolean condition, String message) throws SQLException {
        if (!condition) throw new SQLException(message);
    }
}
