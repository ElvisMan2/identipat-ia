package com.mnk.identipatia.analysis.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.mnk.identipatia.ai.GenerativeAiProvider;
import com.mnk.identipatia.ai.config.AiProperties;
import com.mnk.identipatia.analysis.config.AnalysisProperties;
import com.mnk.identipatia.analysis.dto.AnalysisCreatedResponse;
import com.mnk.identipatia.analysis.model.AnalysisInputType;
import com.mnk.identipatia.analysis.model.AnalysisStatus;
import com.mnk.identipatia.analysis.repository.AnalysisRepository;
import com.mnk.identipatia.analysis.repository.StoredAnalysisResultRepository;
import com.mnk.identipatia.exception.ApiException;
import com.mnk.identipatia.legal.service.TermsAcceptanceService;
import com.mnk.identipatia.model.User;
import com.mnk.identipatia.preprocessing.client.PreprocessingServiceClient;
import com.mnk.identipatia.preprocessing.client.PreprocessingServiceUnavailableException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.http.HttpStatus;
import org.springframework.mock.web.MockMultipartFile;

import java.time.Instant;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.ArgumentMatchers.nullable;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class AnalysisApplicationServiceAdmissionTest {
    @Mock AnalysisRepository analysisRepository;
    @Mock StoredAnalysisResultRepository resultRepository;
    @Mock TermsAcceptanceService termsAcceptanceService;
    @Mock AnalysisProperties analysisProperties;
    @Mock AnalysisProperties.Pdf pdfProperties;
    @Mock AnalysisProperties.Audio audioProperties;
    @Mock AnalysisProperties.Image imageProperties;
    @Mock AiProperties aiProperties;
    @Mock ObjectProvider<GenerativeAiProvider> providers;
    @Mock GenerativeAiProvider provider;
    @Mock PreprocessingServiceClient preprocessingClient;
    @Mock AnalysisAdmissionService admissionService;
    @Mock AnalysisIdempotencyService idempotencyService;
    @Mock ImagePreparationPort imagePreparationPort;

    private AnalysisApplicationService service;
    private AnalysisAccessContext admin;

    @BeforeEach
    void setUp() {
        lenient().when(analysisProperties.pdf()).thenReturn(pdfProperties);
        lenient().when(analysisProperties.audio()).thenReturn(audioProperties);
        lenient().when(analysisProperties.image()).thenReturn(imageProperties);
        lenient().when(imageProperties.maxFileSizeBytes()).thenReturn(5_242_880L);
        lenient().when(imageProperties.maxPixels()).thenReturn(20_000_000L);
        lenient().when(analysisProperties.textMinLength()).thenReturn(20);
        lenient().when(analysisProperties.textMaxLength()).thenReturn(20_000);
        lenient().when(pdfProperties.maxFileSizeBytes()).thenReturn(10_000L);
        lenient().when(audioProperties.maxFileSizeBytes()).thenReturn(10_000L);
        lenient().when(aiProperties.enabled()).thenReturn(true);
        lenient().when(providers.getIfUnique()).thenReturn(provider);
        lenient().when(provider.supportsAttachment("application/pdf")).thenReturn(true);
        service = new AnalysisApplicationService(
                analysisRepository, resultRepository, termsAcceptanceService, analysisProperties,
                aiProperties, providers, new ObjectMapper(), preprocessingClient, admissionService,
                idempotencyService, imagePreparationPort);
        User user = new User();
        user.setUserId(42L);
        admin = AnalysisAccessContext.admin(user);
        lenient().when(idempotencyService.fingerprintFile(any(), any(), any()))
                .thenReturn("payload-digest");
        lenient().when(idempotencyService.claimOrReplay(any(), any(), any(), any()))
                .thenReturn(AnalysisIdempotencyService.Claim.disabled());
    }

    @Test
    void rejectedPdfNeverCallsPython() {
        when(admissionService.reserve(admin, AnalysisInputType.PDF)).thenThrow(capacity());
        MockMultipartFile pdf = new MockMultipartFile(
                "file", "sample.pdf", "application/pdf", "%PDF-valid".getBytes());

        assertThatThrownBy(() -> service.createPdf(admin, pdf))
                .isInstanceOf(ApiException.class)
                .extracting("code").isEqualTo("ANALYSIS_CAPACITY_EXCEEDED");
        verify(preprocessingClient, never()).inspectPdf(any());
    }

    @Test
    void rejectedAudioNeverCallsWhisper() {
        when(admissionService.reserve(admin, AnalysisInputType.AUDIO)).thenThrow(capacity());
        MockMultipartFile audio = new MockMultipartFile(
                "file", "sample.webm", "audio/webm", new byte[] {1, 2, 3});

        assertThatThrownBy(() -> service.createAudio(admin, audio)).isInstanceOf(ApiException.class);
        verify(preprocessingClient, never()).transcribeAudio(any(), any());
    }

    @Test
    void preprocessingFailureReleasesPdfReservation() {
        AnalysisAdmissionService.Reservation reservation =
                new AnalysisAdmissionService.Reservation(java.util.UUID.randomUUID(), true);
        var claim = AnalysisIdempotencyService.Claim.claimed(UUID.randomUUID(), UUID.randomUUID());
        when(idempotencyService.claimOrReplay(any(), any(), any(), any())).thenReturn(claim);
        when(admissionService.reserve(admin, AnalysisInputType.PDF)).thenReturn(reservation);
        when(preprocessingClient.inspectPdf(any()))
                .thenThrow(new PreprocessingServiceUnavailableException("timeout"));
        MockMultipartFile pdf = new MockMultipartFile(
                "file", "sample.pdf", "application/pdf", "%PDF-valid".getBytes());

        assertThatThrownBy(() -> service.createPdf(admin, pdf, "safe-retry-key"))
                .isInstanceOf(ApiException.class);
        verify(admissionService).release(reservation);
        verify(idempotencyService).release(claim);
    }

    @Test
    void providerWithoutPdfSupportRejectsBeforeReservationWithoutTextFallback() {
        when(provider.supportsAttachment("application/pdf")).thenReturn(false);
        MockMultipartFile pdf = new MockMultipartFile(
                "file", "sample.pdf", "application/pdf", "%PDF-valid".getBytes());

        assertThatThrownBy(() -> service.createPdf(admin, pdf))
                .isInstanceOf(ApiException.class)
                .extracting("code").isEqualTo("PDF_MULTIMODAL_PROVIDER_REQUIRED");

        verify(admissionService, never()).reserve(any(), any());
        verify(preprocessingClient, never()).inspectPdf(any());
    }

    @Test
    void idempotencyClaimIsReleasedEvenWhenAdmissionReleaseFailsIndependently() {
        AnalysisAdmissionService.Reservation reservation =
                new AnalysisAdmissionService.Reservation(UUID.randomUUID(), true);
        var claim = AnalysisIdempotencyService.Claim.claimed(UUID.randomUUID(), UUID.randomUUID());
        when(idempotencyService.claimOrReplay(any(), any(), any(), any())).thenReturn(claim);
        when(admissionService.reserve(admin, AnalysisInputType.PDF)).thenReturn(reservation);
        when(preprocessingClient.inspectPdf(any()))
                .thenThrow(new PreprocessingServiceUnavailableException("timeout"));
        doThrow(new IllegalStateException("synthetic admission release failure"))
                .when(admissionService).release(reservation);
        MockMultipartFile pdf = new MockMultipartFile(
                "file", "sample.pdf", "application/pdf", "%PDF-valid".getBytes());

        assertThatThrownBy(() -> service.createPdf(admin, pdf, "safe-retry-key"))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("admission release failure");
        verify(idempotencyService).release(claim);
    }

    @Test
    void acceptedReplayBypassesCurrentQuotaAndAiAvailability() {
        UUID analysisId = UUID.randomUUID();
        var response = new AnalysisCreatedResponse(
                analysisId, AnalysisStatus.RECEIVED, Instant.parse("2026-11-09T12:00:00Z"));
        var replay = AnalysisIdempotencyService.Claim.replay(UUID.randomUUID(), response);
        when(idempotencyService.fingerprintText(any())).thenReturn("payload-digest");
        when(idempotencyService.claimOrReplay(admin, "replay-key", AnalysisInputType.TEXT, "payload-digest"))
                .thenReturn(replay);
        lenient().when(aiProperties.enabled()).thenReturn(false);

        assertThat(service.createText(
                admin, "Descripción suficientemente extensa para recuperar el replay.", "replay-key"))
                .isEqualTo(response);
        verify(admissionService, never()).reserve(any(), any());
        verify(providers, never()).getIfUnique();
    }

    @Test
    void nonUniqueProviderRejectsBeforeReservationAndReleasesIdempotencyClaim() {
        var claim = AnalysisIdempotencyService.Claim.claimed(UUID.randomUUID(), UUID.randomUUID());
        when(idempotencyService.fingerprintText(any())).thenReturn("payload-digest");
        when(idempotencyService.claimOrReplay(
                admin, "provider-check-key", AnalysisInputType.TEXT, "payload-digest"))
                .thenReturn(claim);
        when(providers.getIfUnique()).thenReturn(null);

        assertThatThrownBy(() -> service.createText(
                admin,
                "Descripción suficientemente extensa para comprobar proveedor único.",
                "provider-check-key"))
                .isInstanceOf(ApiException.class)
                .extracting("code")
                .isEqualTo("ANALYSIS_AI_UNAVAILABLE");

        verify(admissionService, never()).reserve(any(), any());
        verify(idempotencyService).release(claim);
    }

    @Test
    void disabledImageRejectsBeforeClaimAndReservation() {
        assertThatThrownBy(() -> service.createImage(admin, image(), null, UUID.randomUUID().toString()))
                .isInstanceOf(ApiException.class)
                .extracting("code").isEqualTo("IMAGE_ANALYSIS_UNAVAILABLE");
        verify(idempotencyService, never()).claimOrReplay(any(), any(), any(), any());
        verify(admissionService, never()).reserve(any(), any());
    }

    @Test
    void enabledImageStillRequiresPreparationAndMultimodalProvider() {
        when(imageProperties.enabled()).thenReturn(true);
        assertThatThrownBy(() -> service.createImage(admin, image(), null, null))
                .isInstanceOf(ApiException.class)
                .extracting("code").isEqualTo("IMAGE_ANALYSIS_UNAVAILABLE");
        verify(admissionService, never()).reserve(any(), any());
    }

    @Test
    void fakePreparationValidatesOutputBeforeConfirmationAndReleasesClaim() {
        enableImage();
        var reservation = new AnalysisAdmissionService.Reservation(UUID.randomUUID(), true);
        var claim = AnalysisIdempotencyService.Claim.claimed(UUID.randomUUID(), UUID.randomUUID());
        when(idempotencyService.claimOrReplay(any(), any(), any(), any())).thenReturn(claim);
        when(admissionService.reserve(admin, AnalysisInputType.IMAGE)).thenReturn(reservation);
        when(imagePreparationPort.prepare(any(), any()))
                .thenReturn(new ImagePreparationPort.PreparedImage(new byte[] {1, 2, 3},
                        "image/png", 10, 10, "test-v1"));

        assertThatThrownBy(() -> service.createImage(admin, image(), "  hola  ", "key"))
                .isInstanceOf(ApiException.class)
                .extracting("code").isEqualTo("INVALID_IMAGE");
        verify(admissionService).release(reservation);
        verify(idempotencyService).release(claim);
        verify(admissionService, never()).confirm(any(), any(), any(), any(), any(), any(), any(), any(), any(), any());
    }

    @Test
    void imageValidationsRejectBeforeClaim() {
        enableImage();
        assertThatThrownBy(() -> service.createImage(admin, new MockMultipartFile(
                "file", "private.jpg", "image/png", new byte[] {(byte) 0xff, (byte) 0xd8, (byte) 0xff}),
                null, null)).isInstanceOf(ApiException.class)
                .extracting("code").isEqualTo("INVALID_IMAGE");
        assertThatThrownBy(() -> service.createImage(admin, image(), "x".repeat(20_001), null))
                .isInstanceOf(ApiException.class)
                .extracting("code").isEqualTo("INVALID_IMAGE_DESCRIPTION");
        verify(idempotencyService, never()).claimOrReplay(any(), any(), any(), any());
    }

    @Test
    void fakeDecoderErrorMapsToControlledInvalidImageAndReleasesReservation() {
        enableImage();
        var reservation = new AnalysisAdmissionService.Reservation(UUID.randomUUID(), true);
        when(admissionService.reserve(admin, AnalysisInputType.IMAGE)).thenReturn(reservation);
        when(imagePreparationPort.prepare(any(), any())).thenThrow(
                new ImagePreparationException(ImagePreparationException.Reason.INVALID_IMAGE));

        assertThatThrownBy(() -> service.createImage(admin, image(), null, null))
                .isInstanceOf(ApiException.class)
                .extracting("code").isEqualTo("INVALID_IMAGE");
        verify(admissionService).release(reservation);
    }

    @Test
    void preparedImageOverLimitIsRejectedBeforePersistence() {
        enableImage();
        byte[] expanded = new byte[5_242_881];
        when(imagePreparationPort.prepare(any(), any())).thenReturn(
                new ImagePreparationPort.PreparedImage(expanded, "image/png", 10, 10, "fake-v1"));
        assertThatThrownBy(() -> service.createImage(admin, image(), null, null))
                .isInstanceOf(ApiException.class)
                .extracting("code").isEqualTo("IMAGE_TOO_LARGE");
        verify(admissionService, never()).confirm(any(), any(), any(), any(), any(), any(), any(), any(), any(), any());
    }

    @Test
    void originalImageOverLimitIsRejectedBeforeClaim() {
        enableImage();
        byte[] oversized = new byte[5_242_881];
        assertThatThrownBy(() -> service.createImage(admin,
                new MockMultipartFile("file", "private.png", "image/png", oversized), null, null))
                .isInstanceOf(ApiException.class)
                .extracting("code").isEqualTo("IMAGE_TOO_LARGE");
        verify(idempotencyService, never()).claimOrReplay(any(), any(), any(), any());
    }

    @Test
    void imageConfirmationFailureReleasesClaimAndReservation() throws Exception {
        enableImage();
        var reservation = new AnalysisAdmissionService.Reservation(UUID.randomUUID(), true);
        var claim = AnalysisIdempotencyService.Claim.claimed(UUID.randomUUID(), UUID.randomUUID());
        when(idempotencyService.claimOrReplay(any(), any(), any(), any())).thenReturn(claim);
        when(admissionService.reserve(admin, AnalysisInputType.IMAGE)).thenReturn(reservation);
        when(imagePreparationPort.prepare(any(), eq("image/png"))).thenReturn(
                new ImagePreparationPort.PreparedImage(image().getBytes(), "image/png", 10, 10, "fake-v1"));
        when(admissionService.confirm(eq(reservation), eq(claim), eq(admin), eq(AnalysisInputType.IMAGE),
                nullable(String.class), nullable(String.class), any(), isNull(), isNull(), any()))
                .thenThrow(new IllegalStateException("synthetic confirmation failure"));

        assertThatThrownBy(() -> service.createImage(admin, image(), "contexto", "key"))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("confirmation failure");
        verify(admissionService).release(reservation);
        verify(idempotencyService).release(claim);
    }

    private void enableImage() {
        lenient().when(imageProperties.enabled()).thenReturn(true);
        lenient().when(imagePreparationPort.available()).thenReturn(true);
        lenient().when(provider.supportsAttachment("image/jpeg")).thenReturn(true);
        lenient().when(provider.supportsAttachment("image/png")).thenReturn(true);
    }

    private static MockMultipartFile image() {
        return new MockMultipartFile("file", "private.png", "image/png",
                new byte[] {(byte) 0x89, 'P', 'N', 'G', 13, 10, 26, 10, 1});
    }

    private static ApiException capacity() {
        return new ApiException(HttpStatus.SERVICE_UNAVAILABLE,
                "ANALYSIS_CAPACITY_EXCEEDED", "Capacity exceeded", 10L);
    }
}
