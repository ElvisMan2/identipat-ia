package com.mnk.identipatia.analysis.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.mnk.identipatia.analysis.config.AnalysisAdmissionProperties;
import com.mnk.identipatia.analysis.dto.AnalysisCreatedResponse;
import com.mnk.identipatia.analysis.model.AnalysisInputType;
import com.mnk.identipatia.analysis.model.AnalysisStatus;
import com.mnk.identipatia.audit.*;
import com.mnk.identipatia.model.User;
import com.mnk.identipatia.model.StandardSession;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;

import java.time.*;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class AnalysisAdmissionAuditTest {
    private final JdbcTemplate jdbc = mock(JdbcTemplate.class);
    private final AnalysisCreationPersistenceService creation = mock(AnalysisCreationPersistenceService.class);
    private final AnalysisIdempotencyService idempotency = mock(AnalysisIdempotencyService.class);
    private final Instant now = Instant.parse("2026-12-18T10:00:00Z");
    private final Clock clock = Clock.fixed(now, ZoneOffset.UTC);
    private final AnalysisAdmissionService service = new AnalysisAdmissionService(jdbc,
            new AnalysisAdmissionProperties(true, 3, 8, 3, 1, 20, 2,
                    Duration.ofMinutes(10), Duration.ofMinutes(1), Duration.ofSeconds(5)),
            creation, idempotency, new JdbcAuditAdapter(new AuditValuesFactory(clock)),
            new TechnicalIdentityProvider(() -> "maintenance-host"));

    @Test
    void reserveAndConfirmUseDistinctMaintenanceAndVerifiedHumanStamps() {
        when(jdbc.queryForObject(eq("SELECT clock_timestamp()"), eq(OffsetDateTime.class)))
                .thenReturn(now.atOffset(ZoneOffset.UTC));
        when(jdbc.queryForObject(anyString(), eq(Long.class), any(Object[].class))).thenReturn(0L);
        when(jdbc.queryForObject(anyString(), eq(Integer.class), any(Object[].class))).thenReturn(1);
        when(jdbc.update(anyString(), any(Object[].class))).thenReturn(1);
        User user = new User();
        user.setUserId(9L);
        AnalysisAccessContext access = AnalysisAccessContext.admin(user, AuditContext.admin(9, "192.0.2.9"));
        var reservation = service.reserve(access, AnalysisInputType.TEXT);
        assertThat(reservation.auditContext()).isEqualTo(access.auditContext());
        var metadata = new ObjectMapper().createObjectNode();
        var created = new AnalysisCreatedResponse(UUID.randomUUID(), AnalysisStatus.RECEIVED, now);
        when(creation.create(eq(access), eq(AnalysisInputType.TEXT), eq("text"), eq("text"), eq(metadata),
                isNull(), isNull(), isNull())).thenReturn(created);
        assertThat(service.confirm(reservation, AnalysisIdempotencyService.Claim.disabled(), access,
                AnalysisInputType.TEXT, "text", "text", metadata, null)).isEqualTo(created);

        List<org.mockito.invocation.Invocation> writes = writes();
        assertThat(writes).hasSize(4); // expiry at reserve and confirm, reservation, acceptance
        String expire = writes.get(0).getArgument(0);
        assertThat(expire).contains("UPDATE \"USR_IDENTIPAT_IA\".\"TT_ADMISION_ANALISIS\"",
                "\"VC_USR_UPD\" = ?", "\"DT_FECHA_UPD\" = ?", "\"VC_HOST_UPD\" = ?",
                "\"DT_FECHA_EXPIRACION\" <= ?");
        assertThat(writes.get(0).getArguments()).contains("PRC:ADMISSION_MAINTENANCE", "maintenance-host");
        assertThat(writes.get(0).getArguments()).hasSize(6);
        String insert = writes.get(1).getArgument(0);
        assertThat(insert).contains("\"VC_USR_INS\"", "\"DT_FECHA_INS\"", "\"VC_HOST_INS\"",
                "NULL, NULL, NULL");
        assertThat(writes.get(1).getArguments()).contains("ADM:9", "192.0.2.9");
        assertThat(writes.get(1).getArguments()).hasSize(10);
        String confirm = writes.get(3).getArgument(0);
        assertThat(confirm).contains("\"VC_ESTADO\" = 'ACCEPTED'", "\"VC_USR_UPD\" = ?",
                "\"DT_FECHA_UPD\" = ?", "\"VC_HOST_UPD\" = ?");
        assertThat(writes.get(3).getArguments()).contains("ADM:9", "192.0.2.9");
        assertThat(writes.get(3).getArguments()).hasSize(8);
        verify(idempotency).accept(any(), eq(created.analysisId()));
    }

    @Test
    void missingIdentityFailsBeforeLockOrWrite() {
        User user = new User();
        user.setUserId(9L);
        assertThatThrownBy(() -> service.reserve(AnalysisAccessContext.admin(user), AnalysisInputType.TEXT))
                .isInstanceOf(AuditContextException.class);
        verifyNoInteractions(jdbc);
    }

    @Test
    void standardAudioQuotaAndCompensatingReleaseRetainScopeAndActor() {
        when(jdbc.queryForObject(eq("SELECT clock_timestamp()"), eq(OffsetDateTime.class)))
                .thenReturn(now.atOffset(ZoneOffset.UTC));
        when(jdbc.queryForObject(anyString(), eq(Long.class), any(Object[].class))).thenReturn(0L);
        when(jdbc.queryForList(anyString(), eq(OffsetDateTime.class), any(Object[].class)))
                .thenReturn(List.of());
        User user = new User();
        user.setUserId(15L);
        StandardSession session = new StandardSession();
        session.setSessionId(UUID.randomUUID());
        AnalysisAccessContext access = AnalysisAccessContext.standard(user, session,
                AuditContext.standard(15, "198.51.100.15"));

        var reservation = service.reserve(access, AnalysisInputType.AUDIO);
        service.release(reservation);
        var quotaReads = mockingDetails(jdbc).getInvocations().stream()
                .filter(invocation -> invocation.getMethod().getName().equals("queryForList")).toList();
        assertThat(quotaReads).hasSize(3);
        for (var read : quotaReads) {
            assertThat((String) read.getArgument(0)).contains(
                    "FROM \"USR_IDENTIPAT_IA\".\"TT_ADMISION_ANALISIS\"",
                    "\"VC_MODO_ACTOR\" = 'STANDARD_SESSION'", "\"DT_FECHA_RESERVA\" > ?");
        }
        assertThat((String) quotaReads.get(2).getArgument(0))
                .contains("\"VC_TIPO_ENTRADA\" = 'AUDIO'");
        var writes = writes();
        assertThat(writes).hasSize(3);
        assertThat(writes.get(1).getArguments()).contains("STD:15", "198.51.100.15");
        assertThat((String) writes.get(2).getArgument(0)).contains(
                "\"VC_ESTADO\" = 'RELEASED'", "\"VC_USR_UPD\" = ?",
                "\"DT_FECHA_UPD\" = ?", "\"VC_HOST_UPD\" = ?");
        assertThat(writes.get(2).getArguments()).contains("STD:15", "198.51.100.15");
    }

    private List<org.mockito.invocation.Invocation> writes() {
        return mockingDetails(jdbc).getInvocations().stream()
                .filter(invocation -> invocation.getMethod().getName().equals("update"))
                .toList();
    }
}
