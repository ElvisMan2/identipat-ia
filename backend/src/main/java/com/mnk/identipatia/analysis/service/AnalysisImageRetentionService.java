package com.mnk.identipatia.analysis.service;

import com.mnk.identipatia.analysis.config.AnalysisProperties;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.sql.Timestamp;
import java.time.Clock;

@Service
public class AnalysisImageRetentionService {
    private final JdbcTemplate jdbc;
    private final AnalysisProperties properties;
    private final Clock clock;

    public AnalysisImageRetentionService(JdbcTemplate jdbc, AnalysisProperties properties, Clock clock) {
        this.jdbc = jdbc;
        this.properties = properties;
        this.clock = clock;
    }

    @Scheduled(fixedDelayString = "#{@analysisImageCleanupIntervalMillis}")
    @Transactional
    public int deleteExpiredTerminalDocuments() {
        return jdbc.update("""
                DELETE FROM analysis_image_documents document
                USING analyses analysis
                WHERE document.analysis_id = analysis.analysis_id
                  AND analysis.status IN ('COMPLETED', 'FAILED')
                  AND analysis.updated_at < ?
                """, Timestamp.from(clock.instant().minus(properties.image().retention())));
    }
}
