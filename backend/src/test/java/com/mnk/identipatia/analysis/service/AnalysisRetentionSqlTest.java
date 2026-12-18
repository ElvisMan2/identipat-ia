package com.mnk.identipatia.analysis.service;

import com.mnk.identipatia.analysis.config.AnalysisProperties;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;

import java.sql.Timestamp;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class AnalysisRetentionSqlTest {
    @Test
    void bothRetentionsDeletePhysicalDocumentsByFunctionalLastChange() {
        JdbcTemplate jdbc = mock(JdbcTemplate.class);
        Instant now = Instant.parse("2026-12-18T10:00:00Z");
        Clock clock = Clock.fixed(now, ZoneOffset.UTC);
        when(jdbc.update(anyString(), any(Object[].class))).thenReturn(2, 3);
        AnalysisProperties properties = new AnalysisProperties(20, 20_000, true,
                Duration.ofSeconds(2), 1, 0, Duration.ofSeconds(120), 2,
                Duration.ofSeconds(5), 4000,
                new AnalysisProperties.Pdf(10_485_760, 50, Duration.ofDays(7), Duration.ofHours(1)),
                new AnalysisProperties.Audio(20_971_520, 180),
                new AnalysisProperties.Image(false, 5_242_880, 20_000_000,
                        Duration.ofDays(5), Duration.ofHours(1)));

        assertThat(new AnalysisPdfRetentionService(jdbc, properties, clock)
                .deleteExpiredTerminalDocuments()).isEqualTo(2);
        assertThat(new AnalysisImageRetentionService(jdbc, properties, clock)
                .deleteExpiredTerminalDocuments()).isEqualTo(3);
        var writes = mockingDetails(jdbc).getInvocations().stream().toList();
        assertThat(writes).hasSize(2);
        assertDelete(writes.get(0).getArgument(0), "TT_DOCUMENTO_PDF_ANALISIS");
        assertDelete(writes.get(1).getArgument(0), "TT_DOCUMENTO_IMAGEN_ANALISIS");
        assertThat(writes.get(0).getArguments()).contains(Timestamp.from(now.minus(Duration.ofDays(7))));
        assertThat(writes.get(1).getArguments()).contains(Timestamp.from(now.minus(Duration.ofDays(5))));
    }

    private static void assertDelete(String sql, String table) {
        assertThat(sql).contains("DELETE FROM \"USR_IDENTIPAT_IA\".\"" + table + "\" document",
                "USING \"USR_IDENTIPAT_IA\".\"TT_ANALISIS\" analysis",
                "document.\"UU_ID_ANALISIS\" = analysis.\"UU_ID_ANALISIS\"",
                "analysis.\"VC_ESTADO\" IN ('COMPLETED', 'FAILED')",
                "analysis.\"DT_ULTIMO_CAMBIO\" < ?")
                .doesNotContain("DT_FECHA_UPD", "UPDATE");
    }
}
