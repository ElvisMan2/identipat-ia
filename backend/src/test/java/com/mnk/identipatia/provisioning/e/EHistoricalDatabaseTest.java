package com.mnk.identipatia.provisioning.e;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

import static com.mnk.identipatia.provisioning.e.EHistoricalDatabase.Scenario;
import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertThrows;

class EHistoricalDatabaseTest {
    @Test
    void permitsOnlyTheApprovedHistoricalSequence() {
        assertDoesNotThrow(() -> {
            Scenario.PHONE.requireNextTarget(0, 12);
            Scenario.PHONE.requireNextTarget(1, 13);
            Scenario.IMAGE.requireNextTarget(0, 15);
            Scenario.IMAGE.requireNextTarget(1, 16);
            Scenario.ADMISSION.requireNextTarget(0, 9);
            Scenario.ADMISSION.requireNextTarget(1, 10);
            Scenario.REPORTING.requireNextTarget(0, 4);
            Scenario.REPORTING.requireNextTarget(1, 17);
            Scenario.GUIDES.requireNextTarget(0, 17);
        });
        assertThrows(IllegalArgumentException.class, () -> Scenario.PHONE.requireNextTarget(0, 13));
        assertThrows(IllegalArgumentException.class, () -> Scenario.IMAGE.requireNextTarget(1, 15));
        assertThrows(IllegalArgumentException.class, () -> Scenario.GUIDES.requireNextTarget(1, 17));
    }

    @ParameterizedTest
    @EnumSource(Scenario.class)
    void rejectsV18ForEveryHistoricalScenario(Scenario scenario) {
        assertThrows(IllegalArgumentException.class, () -> scenario.requireNextTarget(0, 18));
        assertThrows(IllegalArgumentException.class, () -> scenario.requireNextTarget(1, 18));
    }
}
