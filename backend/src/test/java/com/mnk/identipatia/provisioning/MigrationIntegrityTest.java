package com.mnk.identipatia.provisioning;

import org.junit.jupiter.api.Test;
import org.flywaydb.core.api.MigrationInfo;
import org.flywaydb.core.api.MigrationVersion;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Comparator;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class MigrationIntegrityTest {
    @Test void rejectsMissingMigrationResourceInventory() {
        assertThrows(java.io.IOException.class, () -> MigrationIntegrity.require(new MigrationInfo[0]));
    }

    @Test void approvedResourcesMatchLfNormalizedDigests() throws Exception {
        try (var stream = Files.list(Path.of("src/main/resources/db/migration"))) {
            var files = stream.filter(p -> p.getFileName().toString().endsWith(".sql"))
                    .sorted(Comparator.comparingInt(p -> Integer.parseInt(p.getFileName().toString()
                            .replaceFirst("^V([0-9]+)__.*$", "$1")))).toList();
            MigrationInfo[] info = new MigrationInfo[files.size()];
            for (int i = 0; i < files.size(); i++) {
                info[i] = mock(MigrationInfo.class);
                when(info[i].getScript()).thenReturn(files.get(i).getFileName().toString());
                when(info[i].getVersion()).thenReturn(MigrationVersion.fromVersion(Integer.toString(i + 1)));
            }
            assertDoesNotThrow(() -> MigrationIntegrity.require(info));
        }
    }
}
