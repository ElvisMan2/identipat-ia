package com.mnk.identipatia.provisioning;

import java.nio.charset.StandardCharsets;
import java.net.Inet6Address;
import java.net.InetAddress;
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
        if (!isIpLiteralOrHostPrefix(expectedServerAddress))
            throw new IllegalArgumentException("Observed server address must be approved");
    }

    private static boolean isIpLiteralOrHostPrefix(String value) {
        if (value == null || value.isBlank() || value.contains("%")) return false;
        String literal = value;
        String prefix = null;
        int slash = value.indexOf('/');
        if (slash >= 0) {
            if (slash != value.lastIndexOf('/')) return false;
            literal = value.substring(0, slash);
            prefix = value.substring(slash + 1);
            if (!("32".equals(prefix) || "128".equals(prefix))) return false;
        }
        try {
            if (literal.matches("[0-9.]+")) {
                String[] octets = literal.split("\\.", -1);
                if (octets.length != 4) return false;
                for (String octet : octets) {
                    if (octet.isEmpty() || octet.length() > 3
                            || (octet.length() > 1 && octet.charAt(0) == '0')) return false;
                    int number = Integer.parseInt(octet);
                    if (number > 255) return false;
                }
                return prefix == null || "32".equals(prefix);
            }
            // A colon is required before parsing, so InetAddress cannot resolve a DNS name.
            if (!literal.contains(":") || !literal.matches("[0-9A-Fa-f:]+")) return false;
            InetAddress address = InetAddress.getByName(literal);
            return address instanceof Inet6Address && (prefix == null || "128".equals(prefix));
        } catch (Exception invalidAddress) {
            return false;
        }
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
