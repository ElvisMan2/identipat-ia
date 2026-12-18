package com.mnk.identipatia.provisioning;

import java.nio.charset.StandardCharsets;
import java.util.UUID;

/** Values are approved out of band; this object only rejects malformed destinations. */
public record ProvisioningTarget(String environment, String host, int port, String database,
        String maintenanceDatabase, String controlRole, String migratorRole, String runtimeRole,
        UUID operationId, String approvalReference, String expectedServerAddress) {
    public ProvisioningTarget {
        if (!"E_ISOLATED".equals(environment) && !"F_INSTITUTIONAL".equals(environment))
            throw new IllegalArgumentException("Unsupported environment");
        if (host == null || !(host.matches("[A-Za-z0-9][A-Za-z0-9.-]*")
                || host.matches("[0-9A-Fa-f:]+")) || port < 1 || port > 65535)
            throw new IllegalArgumentException("Explicit TCP target required");
        identifier(database); identifier(maintenanceDatabase); identifier(controlRole);
        identifier(migratorRole); identifier(runtimeRole);
        if (database.equals(maintenanceDatabase) || database.equals("postgres") || database.startsWith("template")
                || database.equals("identipatdb")) throw new IllegalArgumentException("Protected database");
        if (controlRole.equals(migratorRole) || runtimeRole.equals(migratorRole)
                || runtimeRole.equals(controlRole)) throw new IllegalArgumentException("Roles must be distinct");
        if (operationId == null || operationId.equals(new UUID(0, 0)) || approvalReference == null
                || !approvalReference.matches("[A-Za-z0-9][A-Za-z0-9._:/-]{7,127}"))
            throw new IllegalArgumentException("External approval and nonzero operation ID required");
        if (expectedServerAddress == null || !(expectedServerAddress.matches("[0-9.]+")
                || expectedServerAddress.matches("[0-9A-Fa-f:]+")))
            throw new IllegalArgumentException("Observed server address must be approved");
    }

    public static String identifier(String value) {
        if (value == null || !value.matches("[A-Za-z_][A-Za-z_0-9]*")
                || value.getBytes(StandardCharsets.UTF_8).length > 63)
            throw new IllegalArgumentException("Invalid SQL identifier");
        return "\"" + value + "\"";
    }

    public String jdbcUrl(String db) {
        identifier(db);
        // URI authority is kept separate from JDBC query parameters; no multi-host or socket URL.
        return "jdbc:postgresql://" + (host.contains(":") ? "[" + host + "]" : host)
                + ":" + port + "/" + db + "?sslmode=verify-full&targetServerType=primary";
    }
}
