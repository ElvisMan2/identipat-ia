package com.mnk.identipatia.provisioning;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.mnk.identipatia.audit.TechnicalIdentityProvider;

import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.time.Clock;

/** Standalone Java entry point. Never registered as a Spring bean or web operation. */
public final class ProvisioningCli {
    private ProvisioningCli() {}

    public static void main(String[] args) throws Exception {
        if (args.length < 3 || args.length > 5) throw new IllegalArgumentException("Invalid CLI contract");
        ObjectMapper json = new ObjectMapper().findAndRegisterModules()
                .enable(com.fasterxml.jackson.databind.DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES)
                .enable(com.fasterxml.jackson.databind.DeserializationFeature.FAIL_ON_MISSING_CREATOR_PROPERTIES)
                .enable(com.fasterxml.jackson.databind.DeserializationFeature.FAIL_ON_NULL_CREATOR_PROPERTIES);
        byte[] targetBytes = Files.readAllBytes(Path.of(args[1]));
        if (!BootstrapManifest.sha(targetBytes).equals(required("IDENTIPAT_APPROVED_TARGET_SHA256")))
            throw new IllegalArgumentException("Target approval digest mismatch");
        ProvisioningTarget target = json.readValue(targetBytes, ProvisioningTarget.class);
        var migrator = new DriverDataSource(target.jdbcUrl(target.database()), target.migratorRole(),
                required("IDENTIPAT_MIGRATOR_PASSWORD"));
        switch (args[0]) {
            case "create" -> {
                if (args.length != 3) throw new IllegalArgumentException("create requires receipt output path");
                var control = new DriverDataSource(target.jdbcUrl(target.maintenanceDatabase()),
                        target.controlRole(), required("IDENTIPAT_CONTROL_PASSWORD"));
                ProvisioningRunner.Receipt receipt = new ProvisioningRunner(target, control, migrator).create();
                Files.write(Path.of(args[2]), json.writeValueAsBytes(receipt), StandardOpenOption.CREATE_NEW);
            }
            case "bootstrap" -> {
                if (args.length != 4) throw new IllegalArgumentException("bootstrap requires receipt and manifest");
                ProvisioningRunner.Receipt receipt = json.readValue(Path.of(args[2]).toFile(),
                        ProvisioningRunner.Receipt.class);
                byte[] bytes = Files.readAllBytes(Path.of(args[3]));
                BootstrapManifest manifest = json.readValue(bytes, BootstrapManifest.class);
                new BootstrapRunner(target, migrator, TechnicalIdentityProvider.fromEnvironment(), Clock.systemUTC())
                        .apply(receipt, manifest, bytes, required("IDENTIPAT_APPROVED_MANIFEST_SHA256"),
                                required("IDENTIPAT_ADMIN_PASSWORD").toCharArray());
            }
            case "prepare-permissions" -> {
                if (args.length != 3) throw new IllegalArgumentException("Receipt required");
                new PrivilegePlan(target, migrator).prepare(json.readValue(Path.of(args[2]).toFile(),
                        ProvisioningRunner.Receipt.class));
            }
            case "open" -> {
                if (args.length != 5) throw new IllegalArgumentException("Opening authorization and manifest required");
                byte[] bytes = Files.readAllBytes(Path.of(args[3]));
                if (!BootstrapManifest.sha(bytes).equals(required("IDENTIPAT_APPROVED_OPEN_SHA256")))
                    throw new IllegalArgumentException("Opening approval digest mismatch");
                byte[] manifestBytes = Files.readAllBytes(Path.of(args[4]));
                BootstrapManifest manifest = json.readValue(manifestBytes, BootstrapManifest.class);
                new PrivilegePlan(target, migrator).open(json.readValue(Path.of(args[2]).toFile(),
                        ProvisioningRunner.Receipt.class),
                        json.readValue(bytes, PrivilegePlan.OpenAuthorization.class), manifest, manifestBytes,
                        required("IDENTIPAT_APPROVED_MANIFEST_SHA256"),
                        required("IDENTIPAT_ADMIN_PASSWORD").toCharArray());
            }
            default -> throw new IllegalArgumentException("Unknown CLI action");
        }
    }

    private static String required(String key) {
        String value = System.getenv(key);
        if (value == null || value.isBlank()) throw new IllegalArgumentException("Missing external input: " + key);
        return value;
    }
}
