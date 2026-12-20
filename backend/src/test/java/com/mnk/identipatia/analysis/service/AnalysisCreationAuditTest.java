package com.mnk.identipatia.analysis.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.mnk.identipatia.analysis.model.*;
import com.mnk.identipatia.analysis.repository.*;
import com.mnk.identipatia.audit.*;
import com.mnk.identipatia.model.StandardSession;
import com.mnk.identipatia.model.User;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Field;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.UUID;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

class AnalysisCreationAuditTest {
    private final AnalysisRepository analyses = mock(AnalysisRepository.class);
    private final AnalysisInputRepository inputs = mock(AnalysisInputRepository.class);
    private final AnalysisPdfDocumentRepository pdfs = mock(AnalysisPdfDocumentRepository.class);
    private final AnalysisImageDocumentRepository images = mock(AnalysisImageDocumentRepository.class);
    private final Instant now = Instant.parse("2026-12-18T10:00:00.123456Z");
    private final Clock clock = Clock.fixed(now.plusNanos(999), ZoneOffset.UTC);
    private final AnalysisCreationPersistenceService service = new AnalysisCreationPersistenceService(
            analyses, inputs, pdfs, images, clock, new JpaAuditAdapter(new AuditValuesFactory(clock)));

    @Test
    void adminAndStandardCreationCarryVerifiedActorAndPeer() throws Exception {
        for (boolean standard : new boolean[] {false, true}) {
            User user = new User();
            user.setUserId(42L);
            AnalysisAccessContext access;
            if (standard) {
                StandardSession session = new StandardSession();
                session.setSessionId(UUID.randomUUID());
                access = AnalysisAccessContext.standard(user, session,
                        AuditContext.standard(42, "192.0.2.4"));
            } else {
                access = AnalysisAccessContext.admin(user, AuditContext.admin(42, "192.0.2.4"));
            }
            var created = service.create(access, AnalysisInputType.TEXT, "original", "processed",
                    new ObjectMapper().createObjectNode(), null);
            var analysis = org.mockito.ArgumentCaptor.forClass(Analysis.class);
            var input = org.mockito.ArgumentCaptor.forClass(AnalysisInput.class);
            verify(analyses, atLeastOnce()).save(analysis.capture());
            verify(inputs, atLeastOnce()).saveAndFlush(input.capture());
            String actor = (standard ? "STD:" : "ADM:") + "42";
            assertInsertion(analysis.getValue(), actor);
            assertInsertion(input.getValue(), actor);
            assertThat(created.createdAt()).isEqualTo(now);
            assertThat(analysis.getValue().getCreatedAt()).isEqualTo(created.createdAt());
            assertThat(input.getValue().getCreatedAt()).isEqualTo(created.createdAt());
            assertThat(created.analysisId()).isEqualTo(analysis.getValue().getAnalysisId());
            clearInvocations(analyses, inputs);
        }
        verifyNoInteractions(pdfs, images);
    }

    @Test
    void binaryModalitiesSealOnlyTheirActualDocument() throws Exception {
        User user = new User();
        user.setUserId(7L);
        var access = AnalysisAccessContext.admin(user, AuditContext.admin(7, "198.51.100.8"));
        var metadata = new ObjectMapper().createObjectNode();
        service.create(access, AnalysisInputType.PDF, null, null, metadata, null,
                new AnalysisCreationPersistenceService.PdfDocumentPayload(new byte[] {1},
                        "application/pdf", "hash"));
        var pdf = org.mockito.ArgumentCaptor.forClass(AnalysisPdfDocument.class);
        verify(pdfs).saveAndFlush(pdf.capture());
        assertInsertion(pdf.getValue(), "ADM:7", "198.51.100.8");
        verifyNoInteractions(images);

        service.create(access, AnalysisInputType.IMAGE, null, null, metadata, null, null,
                new AnalysisCreationPersistenceService.ImageDocumentPayload(new byte[] {2},
                        "image/png", "hash", "original", 1, 1, 1, "v1"));
        var image = org.mockito.ArgumentCaptor.forClass(AnalysisImageDocument.class);
        verify(images).saveAndFlush(image.capture());
        assertInsertion(image.getValue(), "ADM:7", "198.51.100.8");
    }

    @Test
    void missingOrMismatchedIdentityFailsBeforeInsert() {
        User user = new User();
        user.setUserId(3L);
        assertThatThrownBy(() -> AnalysisAccessContext.admin(user, AuditContext.admin(4, "192.0.2.1")))
                .isInstanceOf(AuditContextException.class);
        assertThatThrownBy(() -> service.create(AnalysisAccessContext.admin(user),
                AnalysisInputType.AUDIO, "audio", "transcription", new ObjectMapper().createObjectNode(), null))
                .isInstanceOf(AuditContextException.class);
        verifyNoInteractions(analyses, inputs, pdfs, images);
    }

    private void assertInsertion(JpaAuditFields row, String actor) throws Exception {
        assertInsertion(row, actor, "192.0.2.4");
    }

    private void assertInsertion(JpaAuditFields row, String actor, String host) throws Exception {
        assertThat(field("insertionActor").get(row)).isEqualTo(actor);
        assertThat(field("insertionHost").get(row)).isEqualTo(host);
        assertThat(field("updateActor").get(row)).isNull();
        assertThat(field("updateAt").get(row)).isNull();
        assertThat(field("updateHost").get(row)).isNull();
    }

    private static Field field(String name) throws Exception {
        Field field = JpaAuditFields.class.getDeclaredField(name);
        field.setAccessible(true);
        return field;
    }
}
