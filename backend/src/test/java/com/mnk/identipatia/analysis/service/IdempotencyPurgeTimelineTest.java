package com.mnk.identipatia.analysis.service;

import com.mnk.identipatia.analysis.service.AnalysisIdempotencyServiceIntegrationTest.PurgeTimeline;
import org.junit.jupiter.api.Test;

import java.time.OffsetDateTime;

import static org.assertj.core.api.Assertions.assertThat;

class IdempotencyPurgeTimelineTest {

    private static final OffsetDateTime DATABASE_NOW = OffsetDateTime.parse("2026-12-19T22:00:00Z");

    @Test
    void placesCreationAndRetentionBeforeEvaluationAndTheLeaseAfterIt() {
        var timeline = PurgeTimeline.from(DATABASE_NOW);

        assertThat(timeline.createdAt()).isEqualTo(DATABASE_NOW.minusHours(2));
        assertThat(timeline.expiresAt()).isEqualTo(DATABASE_NOW.minusHours(1));
        assertThat(timeline.leaseUntil()).isEqualTo(DATABASE_NOW.plusHours(1));
        assertThat(timeline.updatedAt()).isEqualTo(DATABASE_NOW);
        assertThat(timeline.isExpiredWithLiveLeaseAt(DATABASE_NOW.plusSeconds(1))).isTrue();
    }

    @Test
    void rejectsRetentionThatPredatesOrCoincidesWithCreation() {
        var expiration = DATABASE_NOW.minusHours(1);
        var lease = DATABASE_NOW.plusHours(1);

        assertThat(new PurgeTimeline(DATABASE_NOW, expiration, lease, DATABASE_NOW)
                .isExpiredWithLiveLeaseAt(DATABASE_NOW)).isFalse();
        assertThat(new PurgeTimeline(expiration, expiration, lease, DATABASE_NOW)
                .isExpiredWithLiveLeaseAt(DATABASE_NOW)).isFalse();
    }

    @Test
    void rejectsUnexpiredRetentionAnExpiredLeaseAndInconsistentAuditTime() {
        var created = DATABASE_NOW.minusHours(2);
        var expiration = DATABASE_NOW.minusHours(1);
        var lease = DATABASE_NOW.plusHours(1);

        assertThat(new PurgeTimeline(created, DATABASE_NOW, lease, DATABASE_NOW)
                .isExpiredWithLiveLeaseAt(DATABASE_NOW)).isFalse();
        assertThat(new PurgeTimeline(created, expiration, DATABASE_NOW, DATABASE_NOW)
                .isExpiredWithLiveLeaseAt(DATABASE_NOW)).isFalse();
        assertThat(new PurgeTimeline(created, expiration, lease, created.minusSeconds(1))
                .isExpiredWithLiveLeaseAt(DATABASE_NOW)).isFalse();
        assertThat(new PurgeTimeline(created, expiration, lease, DATABASE_NOW.plusSeconds(1))
                .isExpiredWithLiveLeaseAt(DATABASE_NOW)).isFalse();
    }
}
