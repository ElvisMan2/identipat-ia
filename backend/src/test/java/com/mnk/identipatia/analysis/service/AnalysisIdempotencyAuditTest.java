package com.mnk.identipatia.analysis.service;

import com.mnk.identipatia.analysis.config.AnalysisIdempotencyProperties;
import com.mnk.identipatia.analysis.model.AnalysisInputType;
import com.mnk.identipatia.audit.*;
import com.mnk.identipatia.model.User;
import com.mnk.identipatia.model.StandardSession;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import java.sql.ResultSet;

import java.time.*;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class AnalysisIdempotencyAuditTest {
    private final JdbcTemplate jdbc = mock(JdbcTemplate.class);
    private final Instant now = Instant.parse("2026-12-18T10:00:00Z");
    private final Clock clock = Clock.fixed(now, ZoneOffset.UTC);
    private final AnalysisIdempotencyService service = new AnalysisIdempotencyService(jdbc,
            new AnalysisIdempotencyProperties(false, 64, Duration.ofMinutes(10),
                    Duration.ofHours(48), Duration.ofSeconds(5),
                    "test-idempotency-hmac-secret-at-least-32-bytes"),
            new JdbcAuditAdapter(new AuditValuesFactory(clock)));

    @Test
    void newClaimAcceptanceAndCompensatingReleaseSealOnlyRealTransitions() {
        when(jdbc.queryForObject(eq("SELECT clock_timestamp()"), eq(OffsetDateTime.class)))
                .thenReturn(now.atOffset(ZoneOffset.UTC));
        when(jdbc.query(anyString(), any(RowMapper.class), any(Object[].class))).thenReturn(List.of());
        when(jdbc.update(anyString(), any(Object[].class))).thenReturn(1);
        User user = new User();
        user.setUserId(11L);
        AnalysisAccessContext access = AnalysisAccessContext.admin(user, AuditContext.admin(11, "192.0.2.11"));

        var first = service.claimOrReplay(access, UUID.randomUUID().toString(), AnalysisInputType.TEXT, "digest");
        assertThat(first.claimed()).isTrue();
        assertThat(first.auditContext()).isEqualTo(access.auditContext());
        service.accept(first, UUID.randomUUID());
        var second = service.claimOrReplay(access, UUID.randomUUID().toString(), AnalysisInputType.PDF, "digest2");
        service.release(second);

        List<org.mockito.invocation.Invocation> writes = mockingDetails(jdbc).getInvocations().stream()
                .filter(invocation -> invocation.getMethod().getName().equals("update")).toList();
        assertThat(writes).hasSize(6); // each claim purges, inserts; acceptance and release update
        String purge = writes.get(0).getArgument(0);
        assertThat(purge).contains("DELETE FROM \"USR_IDENTIPAT_IA\".\"TE_IDEMPOTENCIA_ANALISIS\"",
                "\"DT_FECHA_EXPIRACION\" <= ?");
        String insert = writes.get(1).getArgument(0);
        assertThat(insert).contains("\"VC_USR_INS\"", "\"DT_FECHA_INS\"", "\"VC_HOST_INS\"",
                "NULL, NULL, NULL");
        assertThat(writes.get(1).getArguments()).contains("ADM:11", "192.0.2.11");
        assertThat(writes.get(1).getArguments()).hasSize(15);
        String accept = writes.get(2).getArgument(0);
        assertThat(accept).contains("\"VC_ESTADO\" = 'ACCEPTED'", "\"VC_USR_UPD\" = ?",
                "\"DT_FECHA_UPD\" = ?", "\"VC_HOST_UPD\" = ?");
        assertThat(writes.get(2).getArguments()).contains("ADM:11", "192.0.2.11");
        assertThat(writes.get(2).getArguments()).hasSize(11);
        String release = writes.get(5).getArgument(0);
        assertThat(release).contains("\"VC_ESTADO\" = 'RELEASED'", "\"UU_TOKEN_CLAIM\" = ?",
                "\"VC_USR_UPD\" = ?");
        assertThat(writes.get(5).getArguments()).hasSize(8);
    }

    @Test
    void missingIdentityFailsBeforeLockOrPurge() {
        User user = new User();
        user.setUserId(11L);
        assertThatThrownBy(() -> service.claimOrReplay(AnalysisAccessContext.admin(user),
                UUID.randomUUID().toString(), AnalysisInputType.TEXT, "digest"))
                .isInstanceOf(AuditContextException.class);
        verifyNoInteractions(jdbc);
    }

    @Test
    void acceptedReplayReadsOriginalInsertionTimeWithoutRewritingTheRow() throws Exception {
        when(jdbc.queryForObject(eq("SELECT clock_timestamp()"), eq(OffsetDateTime.class)))
                .thenReturn(now.atOffset(ZoneOffset.UTC));
        UUID analysisId = UUID.randomUUID();
        ResultSet row = mock(ResultSet.class);
        when(row.getObject("UU_ID_IDEMPOTENCIA", UUID.class)).thenReturn(UUID.randomUUID());
        when(row.getString("VC_HASH_SOLICITUD")).thenReturn("same-digest");
        when(row.getString("VC_TIPO_ENTRADA")).thenReturn("TEXT");
        when(row.getString("VC_ESTADO")).thenReturn("ACCEPTED");
        when(row.getObject("UU_ID_ANALISIS", UUID.class)).thenReturn(analysisId);
        when(jdbc.query(anyString(), any(RowMapper.class), any(Object[].class)))
                .thenAnswer(invocation -> List.of(((RowMapper<?>) invocation.getArgument(1)).mapRow(row, 0)));
        ResultSet analysis = mock(ResultSet.class);
        when(analysis.getObject("DT_FECHA_INS", OffsetDateTime.class))
                .thenReturn(now.minusSeconds(20).atOffset(ZoneOffset.UTC));
        when(jdbc.queryForObject(anyString(), any(RowMapper.class), any(Object[].class)))
                .thenAnswer(invocation -> ((RowMapper<?>) invocation.getArgument(1)).mapRow(analysis, 0));
        User user = new User();
        user.setUserId(11L);
        AnalysisAccessContext access = AnalysisAccessContext.admin(user, AuditContext.admin(11, "192.0.2.11"));

        var replay = service.claimOrReplay(access, UUID.randomUUID().toString(), AnalysisInputType.TEXT,
                "same-digest");
        assertThat(replay.replayed()).isTrue();
        assertThat(replay.replay().analysisId()).isEqualTo(analysisId);
        assertThat(replay.replay().createdAt()).isEqualTo(now.minusSeconds(20));
        var writes = mockingDetails(jdbc).getInvocations().stream()
                .filter(invocation -> invocation.getMethod().getName().equals("update"))
                .toList();
        assertThat(writes).hasSize(1);
        assertThat((String) writes.getFirst().getArgument(0)).startsWith("DELETE FROM");
    }

    @Test
    void fingerprintMismatchDoesNotReclaimOrAccept() throws Exception {
        when(jdbc.queryForObject(eq("SELECT clock_timestamp()"), eq(OffsetDateTime.class)))
                .thenReturn(now.atOffset(ZoneOffset.UTC));
        ResultSet row = mock(ResultSet.class);
        when(row.getObject("UU_ID_IDEMPOTENCIA", UUID.class)).thenReturn(UUID.randomUUID());
        when(row.getString("VC_HASH_SOLICITUD")).thenReturn("other-digest");
        when(row.getString("VC_TIPO_ENTRADA")).thenReturn("TEXT");
        when(row.getString("VC_ESTADO")).thenReturn("ACCEPTED");
        when(jdbc.query(anyString(), any(RowMapper.class), any(Object[].class)))
                .thenAnswer(invocation -> List.of(((RowMapper<?>) invocation.getArgument(1)).mapRow(row, 0)));
        User user = new User();
        user.setUserId(11L);
        AnalysisAccessContext access = AnalysisAccessContext.admin(user, AuditContext.admin(11, "192.0.2.11"));

        assertThatThrownBy(() -> service.claimOrReplay(access, UUID.randomUUID().toString(),
                AnalysisInputType.TEXT, "digest"))
                .hasMessageContaining("different analysis request");
        var writes = mockingDetails(jdbc).getInvocations().stream()
                .filter(invocation -> invocation.getMethod().getName().equals("update"))
                .toList();
        assertThat(writes).hasSize(1);
        assertThat((String) writes.getFirst().getArgument(0)).startsWith("DELETE FROM");
    }

    @Test
    void expiredStandardClaimReclaimsWithinItsSessionScopeAndStampsUpdate() throws Exception {
        when(jdbc.queryForObject(eq("SELECT clock_timestamp()"), eq(OffsetDateTime.class)))
                .thenReturn(now.atOffset(ZoneOffset.UTC));
        when(jdbc.update(anyString(), any(Object[].class))).thenReturn(1);
        ResultSet row = mock(ResultSet.class);
        when(row.getObject("UU_ID_IDEMPOTENCIA", UUID.class)).thenReturn(UUID.randomUUID());
        when(row.getString("VC_HASH_SOLICITUD")).thenReturn("digest");
        when(row.getString("VC_TIPO_ENTRADA")).thenReturn("AUDIO");
        when(row.getString("VC_ESTADO")).thenReturn("IN_PROGRESS");
        when(row.getObject("DT_EXPIRACION_CLAIM", OffsetDateTime.class))
                .thenReturn(now.minusSeconds(1).atOffset(ZoneOffset.UTC));
        when(jdbc.query(anyString(), any(RowMapper.class), any(Object[].class)))
                .thenAnswer(invocation -> List.of(((RowMapper<?>) invocation.getArgument(1)).mapRow(row, 0)));
        User user = new User();
        user.setUserId(17L);
        StandardSession session = new StandardSession();
        session.setSessionId(UUID.randomUUID());
        var access = AnalysisAccessContext.standard(user, session, AuditContext.standard(17, "198.51.100.17"));

        var claimed = service.claimOrReplay(access, UUID.randomUUID().toString(),
                AnalysisInputType.AUDIO, "digest");
        assertThat(claimed.claimed()).isTrue();
        var read = mockingDetails(jdbc).getInvocations().stream()
                .filter(invocation -> invocation.getMethod().getName().equals("query"))
                .findFirst().orElseThrow();
        assertThat((String) read.getArgument(0)).contains("\"VC_MODO_ACTOR\" = 'STANDARD_SESSION'",
                "\"UU_ID_SESION\" = ?", "\"VC_HASH_CLAVE\" = ?");
        assertThat(read.getArguments()).contains(session.getSessionId());
        var writes = mockingDetails(jdbc).getInvocations().stream()
                .filter(invocation -> invocation.getMethod().getName().equals("update"))
                .toList();
        assertThat(writes).hasSize(2); // purge then conditional reclaim
        assertThat((String) writes.get(1).getArgument(0)).contains(
                "\"VC_ESTADO\" = 'IN_PROGRESS'", "\"VC_USR_UPD\" = ?",
                "\"DT_FECHA_UPD\" = ?", "\"VC_HOST_UPD\" = ?");
        assertThat(writes.get(1).getArguments()).contains("STD:17", "198.51.100.17");
    }
}
