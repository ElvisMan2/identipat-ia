package com.mnk.identipatia.provisioning.e;

import com.mnk.identipatia.provisioning.DbIdentity;
import com.mnk.identipatia.provisioning.SchemaContract;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

import javax.sql.DataSource;
import java.sql.Connection;

import static org.assertj.core.api.Assertions.assertThat;

/** E05: invokes IdentipatIaApplication.main and its ApplicationPreparedEvent gate. */
@SpringBootTest(useMainMethod = SpringBootTest.UseMainMethod.ALWAYS,
        properties = {"app.analysis.worker-enabled=false", "app.ai.enabled=false"})
@ActiveProfiles("test")
@org.junit.jupiter.api.parallel.ResourceLock("IDENTIPAT_E_PORT")
class EMainGateIT {
    private static EIsolatedDatabase database;

    @DynamicPropertySource
    static void provision(DynamicPropertyRegistry registry) throws Exception {
        database = EIsolatedDatabase.open("main_gate");
        database.register(registry);
    }

    @AfterAll static void close() {
        if (database != null) database.close();
    }

    @Autowired DataSource datasource;

    @Test void actualMainStartsOnlyAgainstApprovedOpenV18() throws Exception {
        try (Connection c = datasource.getConnection()) {
            DbIdentity.read(c).require(database.target(), database.runtimeUsername(), database.receipt().oid());
            SchemaContract.requireMigrated(c, false);
            assertThat(c.getMetaData().getURL()).contains("sslmode=verify-full");
        }
    }
}
