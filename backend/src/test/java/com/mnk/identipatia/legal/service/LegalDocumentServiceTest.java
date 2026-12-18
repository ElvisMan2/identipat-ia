package com.mnk.identipatia.legal.service;

import com.mnk.identipatia.audit.AuditContext;
import com.mnk.identipatia.audit.AuditContextException;
import com.mnk.identipatia.audit.AuditValuesFactory;
import com.mnk.identipatia.audit.JpaAuditAdapter;
import com.mnk.identipatia.legal.dto.LegalDocumentResponse;
import com.mnk.identipatia.legal.dto.UpdateLegalDocumentRequest;
import com.mnk.identipatia.legal.html.LegalDocumentHtmlSanitizer;
import com.mnk.identipatia.legal.model.LegalDocument;
import com.mnk.identipatia.legal.model.LegalDocumentHistory;
import com.mnk.identipatia.legal.repository.LegalDocumentHistoryRepository;
import com.mnk.identipatia.legal.repository.LegalDocumentRepository;
import com.mnk.identipatia.model.User;
import com.mnk.identipatia.repository.UserRepository;
import org.junit.jupiter.api.Test;
import org.springframework.security.core.Authentication;
import org.springframework.test.util.ReflectionTestUtils;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class LegalDocumentServiceTest {

    @Test
    void differentContentsRemainStrictlyMonotonicWhenClockReturnsTheSameInstant() {
        LegalDocumentRepository documentRepository = mock(LegalDocumentRepository.class);
        LegalDocumentHistoryRepository historyRepository = mock(LegalDocumentHistoryRepository.class);
        UserRepository userRepository = mock(UserRepository.class);
        Authentication authentication = mock(Authentication.class);
        Instant fixedInstant = Instant.parse("2026-11-02T12:00:00.123456Z");
        LegalDocumentService service = new LegalDocumentService(
                documentRepository,
                historyRepository,
                new LegalDocumentHtmlSanitizer(),
                new LegalDocumentContentHasher(),
                userRepository,
                Clock.fixed(fixedInstant, ZoneOffset.UTC),
                new JpaAuditAdapter(new AuditValuesFactory(Clock.fixed(fixedInstant, ZoneOffset.UTC))));

        User admin = new User();
        admin.setUserId(42L);
        admin.setDoi("ADMIN-42");
        admin.setUserType("ADMIN");
        admin.setStatus("A");
        when(authentication.isAuthenticated()).thenReturn(true);
        when(authentication.getName()).thenReturn(admin.getDoi());
        when(userRepository.findByDoi(admin.getDoi())).thenReturn(Optional.of(admin));
        when(historyRepository.existsById(any())).thenReturn(false);
        when(documentRepository.save(any(LegalDocument.class))).thenAnswer(invocation -> invocation.getArgument(0));
        when(documentRepository.findCurrentForUpdate()).thenReturn(Optional.empty());

        AuditContext actor = AuditContext.admin(42, "192.0.2.7");
        LegalDocumentResponse first = service.update(
                new UpdateLegalDocumentRequest("A", "<p>Content A</p>"), authentication, actor);
        org.mockito.ArgumentCaptor<LegalDocument> documents = org.mockito.ArgumentCaptor.forClass(LegalDocument.class);
        verify(documentRepository).save(documents.capture());
        LegalDocument persisted = documents.getValue();
        assertThat(ReflectionTestUtils.getField(persisted, "insertionActor")).isEqualTo("ADM:42");
        assertThat(ReflectionTestUtils.getField(persisted, "insertionHost")).isEqualTo("192.0.2.7");
        assertThat(ReflectionTestUtils.getField(persisted, "updateActor")).isNull();
        org.mockito.ArgumentCaptor<LegalDocumentHistory> histories = org.mockito.ArgumentCaptor.forClass(LegalDocumentHistory.class);
        verify(historyRepository).save(histories.capture());
        assertThat(ReflectionTestUtils.getField(histories.getValue(), "insertionActor")).isEqualTo("ADM:42");
        assertThat(ReflectionTestUtils.getField(histories.getValue(), "updateActor")).isNull();

        when(documentRepository.findCurrentForUpdate()).thenReturn(Optional.of(persisted));

        LegalDocumentResponse second = service.update(
                new UpdateLegalDocumentRequest("B", "<p>Content B</p>"), authentication, actor);

        assertThat(first.updatedAt()).isEqualTo(fixedInstant);
        assertThat(second.updatedAt()).isEqualTo(fixedInstant.plus(1, ChronoUnit.MICROS));
        assertThat(second.updatedAt()).isAfter(first.updatedAt());
        assertThat(second.documentId()).isEqualTo(first.documentId());
        assertThat(ReflectionTestUtils.getField(persisted, "insertionActor")).isEqualTo("ADM:42");
        assertThat(ReflectionTestUtils.getField(persisted, "updateActor")).isEqualTo("ADM:42");
        assertThat(ReflectionTestUtils.getField(persisted, "updateHost")).isEqualTo("192.0.2.7");
        assertThat(ReflectionTestUtils.getField(persisted, "updateAt")).isEqualTo(fixedInstant);
        verify(documentRepository, org.mockito.Mockito.times(2)).save(any(LegalDocument.class));
    }

    @Test
    void unchangedDocumentCreatesNoAuditWrite() {
        var documents = mock(LegalDocumentRepository.class);
        var histories = mock(LegalDocumentHistoryRepository.class);
        var users = mock(UserRepository.class);
        var authentication = mock(Authentication.class);
        Instant now = Instant.parse("2026-12-17T12:00:00Z");
        var service = new LegalDocumentService(documents, histories, new LegalDocumentHtmlSanitizer(),
                new LegalDocumentContentHasher(), users, Clock.fixed(now, ZoneOffset.UTC),
                new JpaAuditAdapter(new AuditValuesFactory(Clock.fixed(now, ZoneOffset.UTC))));
        var request = new UpdateLegalDocumentRequest("A", "<p>Content A</p>");
        var existing = new LegalDocument();
        existing.setTitle("A");
        existing.setContentHtml("<p>Content A</p>");
        existing.setContentSha256(new LegalDocumentContentHasher().sha256("A", "<p>Content A</p>"));
        existing.setUpdatedAt(now);
        when(documents.findCurrentForUpdate()).thenReturn(Optional.of(existing));

        service.update(request, authentication, AuditContext.admin(42, "192.0.2.7"));

        verify(documents, never()).save(any());
        verify(histories, never()).save(any());
        assertThat(ReflectionTestUtils.getField(existing, "updateActor")).isNull();
    }

    @Test
    void wrongAdminAuditIdentityCannotWriteLegalDocument() {
        var documents = mock(LegalDocumentRepository.class);
        var histories = mock(LegalDocumentHistoryRepository.class);
        var users = mock(UserRepository.class);
        var authentication = mock(Authentication.class);
        Instant now = Instant.parse("2026-12-17T12:00:00Z");
        var service = new LegalDocumentService(documents, histories, new LegalDocumentHtmlSanitizer(),
                new LegalDocumentContentHasher(), users, Clock.fixed(now, ZoneOffset.UTC),
                new JpaAuditAdapter(new AuditValuesFactory(Clock.fixed(now, ZoneOffset.UTC))));
        User admin = new User();
        admin.setUserId(42L);
        admin.setUserType("ADMIN");
        admin.setStatus("A");
        when(authentication.isAuthenticated()).thenReturn(true);
        when(authentication.getName()).thenReturn("admin");
        when(users.findByDoi("admin")).thenReturn(Optional.of(admin));

        assertThrows(AuditContextException.class, () -> service.update(
                new UpdateLegalDocumentRequest("A", "<p>Content A</p>"), authentication,
                AuditContext.admin(43, "192.0.2.7")));
        verify(documents, never()).save(any());
        verify(histories, never()).save(any());
    }
}
