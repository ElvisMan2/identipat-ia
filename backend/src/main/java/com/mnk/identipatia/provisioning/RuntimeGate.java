package com.mnk.identipatia.provisioning;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.core.env.Environment;

import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;

/** Called before Spring creates the web server, worker or scheduler. */
public final class RuntimeGate {
    private RuntimeGate() {}

    public static void requireReady(Environment environment) {
        try {
            String path = required(environment, "IDENTIPAT_OPEN_AUTH_PATH");
            byte[] bytes = Files.readAllBytes(Path.of(path));
            if (!BootstrapManifest.sha(bytes).equals(required(environment, "IDENTIPAT_OPEN_AUTH_SHA256")))
                throw new IllegalStateException("Opening authorization digest mismatch");
            PrivilegePlan.OpenAuthorization auth = new ObjectMapper()
                    .enable(com.fasterxml.jackson.databind.DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES)
                    .enable(com.fasterxml.jackson.databind.DeserializationFeature.FAIL_ON_MISSING_CREATOR_PROPERTIES)
                    .enable(com.fasterxml.jackson.databind.DeserializationFeature.FAIL_ON_NULL_CREATOR_PROPERTIES)
                    .readValue(bytes,
                    PrivilegePlan.OpenAuthorization.class);
            if (!required(environment, "IDENTIPAT_ENV").equals(auth.environment())
                    || (!"E_ISOLATED".equals(auth.environment()) && !"F_INSTITUTIONAL".equals(auth.environment()))
                    || auth.operationId() == null || auth.operationId().equals(new java.util.UUID(0, 0))
                    || auth.approvalReference() == null || auth.approvalReference().isBlank())
                throw new IllegalStateException("Opening authorization invalid");
            DataSourceSettings settings = dataSourceSettings(environment);
            String user = settings.username();
            try (Connection c = new DriverDataSource(settings.url(), user, settings.password())
                    .getConnection()) {
                DbIdentity id = DbIdentity.read(c);
                if (!auth.database().equals(id.database()) || auth.oid() != id.oid()
                        || !auth.address().equals(id.address()) || auth.port() != id.port()
                        || !user.equals(id.user()) || !user.equals(auth.runtimeRole()) || !id.directRole()
                        || id.serverVersion() < 160000
                        || id.serverVersion() >= 170000 || id.recovery())
                    throw new IllegalStateException("Runtime destination mismatch");
                SchemaContract.requireMigrated(c, false);
                RuntimeDatabaseChecks.requireContent(c);
                RuntimeDatabaseChecks.requireRuntimeRights(c, user);
            }
        } catch (Exception failure) {
            throw new IllegalStateException("Operational startup denied", failure);
        }
    }
    /** Resolve the same Spring DataSource properties after all Boot configuration sources load. */
    static DataSourceSettings dataSourceSettings(Environment environment) {
        if (!"org.postgresql.Driver".equals(required(environment, "spring.datasource.driver-class-name")))
            throw new IllegalStateException("Runtime datasource driver mismatch");
        // Boot's Hikari binding can override DataSourceProperties after it resolves url/user/password.
        // Reject those alternate identity/destination inputs rather than checking a different connection.
        for (String key : new String[]{"spring.datasource.type", "spring.datasource.jndi-name",
                "spring.datasource.hikari.jdbc-url", "spring.datasource.hikari.username",
                "spring.datasource.hikari.password", "spring.datasource.hikari.data-source-class-name",
                "spring.datasource.hikari.driver-class-name",
                "spring.datasource.hikari.connection-init-sql"}) {
            if (environment.getProperty(key) != null)
                throw new IllegalStateException("Alternate runtime datasource configuration forbidden: " + key);
        }
        if (Binder.get(environment).bind("spring.datasource.hikari.data-source-properties",
                java.util.Map.class).isBound())
            throw new IllegalStateException("Alternate runtime datasource properties forbidden");
        return new DataSourceSettings(required(environment, "spring.datasource.url"),
                required(environment, "spring.datasource.username"),
                required(environment, "spring.datasource.password"));
    }
    record DataSourceSettings(String url, String username, String password) {}

    private static String required(Environment env, String key) {
        String value = env.getProperty(key);
        if (value == null || value.isBlank()) throw new IllegalStateException("Missing runtime gate input: " + key);
        return value;
    }
}
