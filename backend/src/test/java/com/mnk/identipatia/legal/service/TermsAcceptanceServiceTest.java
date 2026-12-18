package com.mnk.identipatia.legal.service;

import com.mnk.identipatia.audit.AuditContext;
import com.mnk.identipatia.audit.AuditContextException;
import com.mnk.identipatia.audit.AuditValuesFactory;
import com.mnk.identipatia.legal.model.LegalDocument;
import com.mnk.identipatia.legal.model.UserTermsAcceptance;
import com.mnk.identipatia.legal.repository.LegalDocumentRepository;
import com.mnk.identipatia.legal.repository.UserTermsAcceptanceRepository;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.data.jpa.repository.Query;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class TermsAcceptanceServiceTest {
    private static final Instant NOW = Instant.parse("2026-12-17T12:00:00Z");
    private static final Instant VIGENCIA = NOW.minusSeconds(3600);
    private static final String HASH = "a".repeat(64);
    private final LegalDocumentRepository documents = mock(LegalDocumentRepository.class);
    private final UserTermsAcceptanceRepository acceptances = mock(UserTermsAcceptanceRepository.class);
    private final Clock clock = Clock.fixed(NOW, ZoneOffset.UTC);
    private final TermsAcceptanceService service = new TermsAcceptanceService(documents, acceptances,
            clock, new AuditValuesFactory(clock));

    @Test
    void registrationAcceptanceUsesFixedActorAfterGeneratedUserId() {
        UserTermsAcceptance saved = existing(NOW);
        when(documents.findCurrent()).thenReturn(Optional.of(document()));
        when(acceptances.findByUserIdAndAcceptedContentSha256AndAcceptedDocumentUpdatedAt(17L, HASH, VIGENCIA))
                .thenReturn(Optional.of(saved));

        assertSame(saved, service.acceptCurrent(17L, HASH, TermsAcceptanceService.STANDARD_REGISTRATION,
                AuditContext.registrationTerms("192.0.2.7")));

        ArgumentCaptor<UUID> id = ArgumentCaptor.forClass(UUID.class);
        verify(acceptances).insertIfAbsent(id.capture(), eq(17L), eq(HASH), eq(VIGENCIA), eq(NOW),
                eq(TermsAcceptanceService.STANDARD_REGISTRATION), eq("REG:TERMS"), eq(NOW), eq("192.0.2.7"));
        assertNotNull(id.getValue());
    }

    @Test
    void validatedStandardAcceptanceAndDuplicateKeepOriginalRow() {
        Instant original = NOW.minusSeconds(120);
        UserTermsAcceptance saved = existing(original);
        when(documents.findCurrent()).thenReturn(Optional.of(document()));
        when(acceptances.insertIfAbsent(any(), anyLong(), anyString(), any(), any(), anyString(),
                anyString(), any(), anyString())).thenReturn(0);
        when(acceptances.findByUserIdAndAcceptedContentSha256AndAcceptedDocumentUpdatedAt(17L, HASH, VIGENCIA))
                .thenReturn(Optional.of(saved));

        assertSame(saved, service.acceptCurrent(17L, HASH, TermsAcceptanceService.STANDARD_WEB,
                AuditContext.standard(17, "192.0.2.7")));
        assertEquals(original, saved.getAcceptedAt());
        verify(acceptances).insertIfAbsent(any(), eq(17L), eq(HASH), eq(VIGENCIA), eq(NOW),
                eq(TermsAcceptanceService.STANDARD_WEB), eq("STD:17"), eq(NOW), eq("192.0.2.7"));
        verify(acceptances, never()).save(any());
    }

    @Test
    void invalidSourceActorOrUserCannotWriteAcceptance() {
        assertThrows(AuditContextException.class, () -> service.acceptCurrent(0L, HASH,
                TermsAcceptanceService.STANDARD_REGISTRATION, AuditContext.registrationTerms("192.0.2.7")));
        assertThrows(AuditContextException.class, () -> service.acceptCurrent(17L, HASH,
                TermsAcceptanceService.STANDARD_REGISTRATION, AuditContext.registration("192.0.2.7")));
        assertThrows(AuditContextException.class, () -> service.acceptCurrent(17L, HASH,
                TermsAcceptanceService.STANDARD_WEB, AuditContext.standard(18, "192.0.2.7")));
        assertThrows(AuditContextException.class, () -> service.acceptCurrent(17L, HASH,
                TermsAcceptanceService.STANDARD_WEB, AuditContext.registrationTerms("192.0.2.7")));
        assertThrows(AuditContextException.class, () -> service.acceptCurrent(17L, HASH,
                "OTHER", AuditContext.standard(17, "192.0.2.7")));
        verifyNoInteractions(documents, acceptances);
    }

    @Test
    void nativeInsertQuotesV18PhysicalIdentifiersAndKeepsConflictNoOp() throws Exception {
        String sql = UserTermsAcceptanceRepository.class.getMethod("insertIfAbsent", UUID.class, Long.class,
                String.class, Instant.class, Instant.class, String.class, String.class, Instant.class, String.class)
                .getAnnotation(Query.class).value();
        assertTrue(sql.contains("\"USR_IDENTIPAT_IA\".\"TH_ACEPTACION_TERMINOS\""));
        for (String column : new String[] {"UU_ID_ACEPTACION", "NU_ID_USUARIO", "CH_HASH_CONTENIDO_ACEPTADO",
                "DT_VIGENCIA_ACEPTADA", "DT_FECHA_ACEPTACION", "VC_ORIGEN", "VC_USR_INS",
                "DT_FECHA_INS", "VC_HOST_INS", "VC_USR_UPD", "DT_FECHA_UPD", "VC_HOST_UPD"}) {
            assertTrue(sql.contains("\"" + column + "\""), column);
        }
        assertTrue(sql.contains("NULL, NULL, NULL"));
        assertTrue(sql.contains("ON CONFLICT (\"NU_ID_USUARIO\", \"CH_HASH_CONTENIDO_ACEPTADO\", "
                + "\"DT_VIGENCIA_ACEPTADA\") DO NOTHING"));
    }

    private static LegalDocument document() {
        LegalDocument document = new LegalDocument();
        document.setContentSha256(HASH);
        document.setUpdatedAt(VIGENCIA);
        return document;
    }

    private static UserTermsAcceptance existing(Instant acceptedAt) {
        UserTermsAcceptance acceptance = new UserTermsAcceptance();
        acceptance.setUserId(17L);
        acceptance.setAcceptedContentSha256(HASH);
        acceptance.setAcceptedDocumentUpdatedAt(VIGENCIA);
        acceptance.setAcceptedAt(acceptedAt);
        return acceptance;
    }
}
