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
                DELETE FROM "USR_IDENTIPAT_IA"."TT_DOCUMENTO_IMAGEN_ANALISIS" document
                USING "USR_IDENTIPAT_IA"."TT_ANALISIS" analysis
                WHERE document."UU_ID_ANALISIS" = analysis."UU_ID_ANALISIS"
                  AND analysis."VC_ESTADO" IN ('COMPLETED', 'FAILED')
                  AND analysis."DT_ULTIMO_CAMBIO" < ?
                """, Timestamp.from(clock.instant().minus(properties.image().retention())));
    }
}
