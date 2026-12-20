package com.mnk.identipatia.analysis;

import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.Objects;
import java.util.concurrent.atomic.AtomicReference;

@TestConfiguration(proxyBeanMethods = false)
public class AdmissionTestClockConfiguration {
    @Bean
    @Primary
    public AdjustableUtcClock admissionTestClock() {
        return new AdjustableUtcClock(new AtomicReference<>(Instant.now()), ZoneOffset.UTC);
    }

    public static final class AdjustableUtcClock extends Clock {
        private final AtomicReference<Instant> instant;
        private final ZoneId zone;

        private AdjustableUtcClock(AtomicReference<Instant> instant, ZoneId zone) {
            this.instant = instant;
            this.zone = zone;
        }

        public void resetTo(Instant value) {
            instant.set(Objects.requireNonNull(value));
        }

        @Override
        public Instant instant() {
            return instant.get();
        }

        @Override
        public ZoneId getZone() {
            return zone;
        }

        @Override
        public Clock withZone(ZoneId newZone) {
            Objects.requireNonNull(newZone);
            return zone.equals(newZone) ? this : new AdjustableUtcClock(instant, newZone);
        }
    }
}
