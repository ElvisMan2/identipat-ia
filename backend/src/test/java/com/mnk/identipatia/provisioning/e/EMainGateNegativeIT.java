package com.mnk.identipatia.provisioning.e;

import com.mnk.identipatia.IdentipatIaApplication;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** E05: the real main listener must reject authorization before context refresh. */
class EMainGateNegativeIT {
    @Test void actualMainRejectsMissingOpeningAuthorizationBeforeStartup() {
        assertThatThrownBy(() -> IdentipatIaApplication.main(new String[]{
                "--IDENTIPAT_OPEN_AUTH_PATH=",
                "--IDENTIPAT_OPEN_AUTH_SHA256=",
                "--IDENTIPAT_ENV=E_ISOLATED"}))
                .isInstanceOf(Exception.class)
                .hasStackTraceContaining("Operational startup denied");
    }
}
