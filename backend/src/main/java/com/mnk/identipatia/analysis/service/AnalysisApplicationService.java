package com.mnk.identipatia.analysis.service;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.mnk.identipatia.ai.GenerativeAiProvider;
import com.mnk.identipatia.ai.config.AiProperties;
import com.mnk.identipatia.analysis.config.AnalysisProperties;
import com.mnk.identipatia.analysis.dto.AnalysisCreatedResponse;
import com.mnk.identipatia.analysis.dto.AnalysisFailureResponse;
import com.mnk.identipatia.analysis.dto.AnalysisResponse;
import com.mnk.identipatia.analysis.model.Analysis;
import com.mnk.identipatia.analysis.model.AnalysisFailureCode;
import com.mnk.identipatia.analysis.model.AnalysisInputType;
import com.mnk.identipatia.analysis.model.AnalysisStatus;
import com.mnk.identipatia.analysis.model.StoredAnalysisResult;
import com.mnk.identipatia.analysis.repository.AnalysisRepository;
import com.mnk.identipatia.analysis.repository.StoredAnalysisResultRepository;
import com.mnk.identipatia.analysis.result.AnalysisResult;
import com.mnk.identipatia.analysis.result.AnalysisResultReader;
import com.mnk.identipatia.exception.ApiException;
import com.mnk.identipatia.legal.model.UserTermsAcceptance;
import com.mnk.identipatia.legal.service.TermsAcceptanceService;
import com.mnk.identipatia.preprocessing.client.AudioTranscriptionResponse;
import com.mnk.identipatia.preprocessing.client.PdfInspectionResponse;
import com.mnk.identipatia.preprocessing.client.PreprocessingAudioException;
import com.mnk.identipatia.preprocessing.client.PreprocessingPdfException;
import com.mnk.identipatia.preprocessing.client.PreprocessingServiceClient;
import com.mnk.identipatia.preprocessing.client.PreprocessingServiceUnavailableException;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.Locale;
import java.util.List;
import java.util.Set;
import java.util.UUID;

@Service
public class AnalysisApplicationService {
    private static final String PUBLIC_TEMPORARY_CODE = "ANALYSIS_TEMPORARILY_UNAVAILABLE";
    private static final String PUBLIC_TEMPORARY_MESSAGE = "No fue posible completar el análisis en este momento.";
    private static final byte[] PDF_SIGNATURE = {'%', 'P', 'D', 'F', '-'};
    private static final byte[] PNG_SIGNATURE = {(byte) 0x89, 'P', 'N', 'G', 13, 10, 26, 10};
    private static final Set<String> SUPPORTED_AUDIO_MEDIA_TYPES = Set.of(
            "audio/webm",
            "audio/mpeg",
            "audio/mp4",
            "video/mp4",
            "audio/x-m4a",
            "audio/3gpp",
            "video/3gpp",
            "audio/wav",
            "audio/x-wav",
            "audio/ogg",
            "audio/flac");

    private final AnalysisRepository analysisRepository;
    private final StoredAnalysisResultRepository resultRepository;
    private final TermsAcceptanceService termsAcceptanceService;
    private final AnalysisProperties analysisProperties;
    private final AiProperties aiProperties;
    private final ObjectProvider<GenerativeAiProvider> provider;
    private final ObjectMapper objectMapper;
    private final PreprocessingServiceClient preprocessingClient;
    private final AnalysisAdmissionService admissionService;
    private final AnalysisIdempotencyService idempotencyService;
    private final ImagePreparationPort imagePreparationPort;

    public AnalysisApplicationService(
            AnalysisRepository analysisRepository,
            StoredAnalysisResultRepository resultRepository,
            TermsAcceptanceService termsAcceptanceService,
            AnalysisProperties analysisProperties,
            AiProperties aiProperties,
            ObjectProvider<GenerativeAiProvider> provider,
            ObjectMapper objectMapper,
            PreprocessingServiceClient preprocessingClient,
            AnalysisAdmissionService admissionService,
            AnalysisIdempotencyService idempotencyService,
            ImagePreparationPort imagePreparationPort) {
        this.analysisRepository = analysisRepository;
        this.resultRepository = resultRepository;
        this.termsAcceptanceService = termsAcceptanceService;
        this.analysisProperties = analysisProperties;
        this.aiProperties = aiProperties;
        this.provider = provider;
        this.objectMapper = objectMapper;
        this.preprocessingClient = preprocessingClient;
        this.admissionService = admissionService;
        this.idempotencyService = idempotencyService;
        this.imagePreparationPort = imagePreparationPort;
    }

    public AnalysisCreatedResponse createText(AnalysisAccessContext access, String originalText) {
        return createText(access, originalText, null);
    }

    public AnalysisCreatedResponse createText(
            AnalysisAccessContext access, String originalText, String idempotencyKey) {
        UserTermsAcceptance acceptance = access.mode() == AnalysisAccessContext.Mode.STANDARD_SESSION
                ? termsAcceptanceService.requireCurrentAcceptance(access.user().getUserId()) : null;
        String processedText = TextNormalizer.normalize(originalText);
        validateTextLength(processedText);
        AnalysisIdempotencyService.Claim claim = idempotencyService.claimOrReplay(
                access, idempotencyKey, AnalysisInputType.TEXT,
                idempotencyService.fingerprintText(originalText));
        if (claim.replayed()) {
            return claim.replay();
        }
        AnalysisAdmissionService.Reservation reservation = null;
        try {
            ensureAiAvailable();
            reservation = admissionService.reserve(access, AnalysisInputType.TEXT);
            return admissionService.confirm(reservation, claim, access, AnalysisInputType.TEXT,
                    originalText, processedText, objectMapper.createObjectNode(), acceptance);
        } catch (RuntimeException exception) {
            releaseFailedAttempt(reservation, claim);
            throw exception;
        }
    }

    public AnalysisCreatedResponse createPdf(AnalysisAccessContext access, MultipartFile file) {
        return createPdf(access, file, null);
    }

    public AnalysisCreatedResponse createPdf(
            AnalysisAccessContext access, MultipartFile file, String idempotencyKey) {
        UserTermsAcceptance acceptance = access.mode() == AnalysisAccessContext.Mode.STANDARD_SESSION
                ? termsAcceptanceService.requireCurrentAcceptance(access.user().getUserId()) : null;
        byte[] pdfBytes = validateAndReadPdf(file);
        AnalysisIdempotencyService.Claim claim = idempotencyService.claimOrReplay(
                access, idempotencyKey, AnalysisInputType.PDF,
                idempotencyService.fingerprintFile(
                        AnalysisInputType.PDF, "application/pdf", pdfBytes));
        if (claim.replayed()) {
            return claim.replay();
        }
        AnalysisAdmissionService.Reservation reservation = null;

        try {
            ensurePdfAiAvailable();
            reservation = admissionService.reserve(access, AnalysisInputType.PDF);
            PdfInspectionResponse inspection;
            try {
                inspection = preprocessingClient.inspectPdf(pdfBytes);
            } catch (PreprocessingPdfException exception) {
                throw mapPdfError(exception.getCode());
            } catch (PreprocessingServiceUnavailableException exception) {
                throw new ApiException(HttpStatus.SERVICE_UNAVAILABLE, "PREPROCESSING_SERVICE_UNAVAILABLE",
                        "PDF preprocessing is temporarily unavailable");
            }

            if (inspection.pageCount() > analysisProperties.pdf().maxPages()) {
                throw pdfError("PDF_PAGE_LIMIT_EXCEEDED", "The PDF exceeds the configured page limit");
            }

            ObjectNode metadata = objectMapper.createObjectNode();
            metadata.put("mediaType", "application/pdf");
            metadata.put("sizeBytes", pdfBytes.length);
            metadata.put("pageCount", inspection.pageCount());
            metadata.put("hasTextLayer", inspection.hasTextLayer());
            metadata.put("characterCount", inspection.characterCount());
            metadata.put("extractionMethod", inspection.extractionMethod());
            String digest = sha256(pdfBytes);
            metadata.put("sha256", digest);
            return admissionService.confirm(reservation, claim, access, AnalysisInputType.PDF,
                    null, null, metadata, acceptance,
                    new AnalysisCreationPersistenceService.PdfDocumentPayload(
                            pdfBytes, "application/pdf", digest));
        } catch (RuntimeException exception) {
            releaseFailedAttempt(reservation, claim);
            throw exception;
        }
    }

    public AnalysisCreatedResponse createAudio(AnalysisAccessContext access, MultipartFile file) {
        return createAudio(access, file, null);
    }

    public AnalysisCreatedResponse createImage(AnalysisAccessContext access, MultipartFile file,
            String description, String idempotencyKey) {
        return createImage(access, file == null ? List.of() : List.of(file), description, idempotencyKey);
    }

    public AnalysisCreatedResponse createImage(AnalysisAccessContext access, List<MultipartFile> files,
            String description, String idempotencyKey) {
        UserTermsAcceptance acceptance = access.mode() == AnalysisAccessContext.Mode.STANDARD_SESSION
                ? termsAcceptanceService.requireCurrentAcceptance(access.user().getUserId()) : null;
        ensureImageAvailable();
        if (files == null || files.size() != 1) {
            throw new ApiException(HttpStatus.UNPROCESSABLE_ENTITY, "INVALID_IMAGE",
                    "Exactly one image file is required");
        }
        MultipartFile file = files.getFirst();
        ValidatedImage original = validateAndReadImage(file);
        String processedDescription = TextNormalizer.normalize(description);
        if (processedDescription != null && processedDescription.codePointCount(0, processedDescription.length()) > 20_000) {
            throw new ApiException(HttpStatus.UNPROCESSABLE_ENTITY, "INVALID_IMAGE_DESCRIPTION",
                    "Image description exceeds the configured limit");
        }
        if (processedDescription != null && processedDescription.isBlank()) {
            processedDescription = null;
        }
        AnalysisIdempotencyService.Claim claim = idempotencyService.claimOrReplay(
                access, idempotencyKey, AnalysisInputType.IMAGE,
                idempotencyService.fingerprintImage(original.mediaType(), original.bytes(), processedDescription));
        if (claim.replayed()) {
            return claim.replay();
        }
        AnalysisAdmissionService.Reservation reservation = null;
        try {
            reservation = admissionService.reserve(access, AnalysisInputType.IMAGE);
            ImagePreparationPort.PreparedImage prepared;
            try {
                prepared = imagePreparationPort.prepare(original.bytes().clone(), original.mediaType());
            } catch (ImagePreparationException exception) {
                throw mapImagePreparationError(exception.reason());
            } catch (RuntimeException exception) {
                throw new ApiException(HttpStatus.SERVICE_UNAVAILABLE, "PREPROCESSING_SERVICE_UNAVAILABLE",
                        "Image preprocessing is temporarily unavailable");
            }
            validatePreparedImage(prepared);
            byte[] normalizedBytes = prepared.content();
            String normalizedHash = sha256(normalizedBytes);
            String originalHash = sha256(original.bytes());
            ObjectNode metadata = objectMapper.createObjectNode();
            metadata.put("mediaType", prepared.mediaType());
            metadata.put("sizeBytes", normalizedBytes.length);
            metadata.put("sha256", normalizedHash);
            metadata.put("originalMediaType", original.mediaType());
            metadata.put("originalSizeBytes", original.bytes().length);
            metadata.put("originalSha256", originalHash);
            metadata.put("width", prepared.width());
            metadata.put("height", prepared.height());
            metadata.put("normalizationVersion", prepared.normalizationVersion());
            return admissionService.confirm(reservation, claim, access, AnalysisInputType.IMAGE,
                    processedDescription == null ? null : description, processedDescription,
                    metadata, acceptance, null,
                    new AnalysisCreationPersistenceService.ImageDocumentPayload(normalizedBytes,
                            prepared.mediaType(), normalizedHash, originalHash, original.bytes().length,
                            prepared.width(), prepared.height(), prepared.normalizationVersion()));
        } catch (RuntimeException exception) {
            releaseFailedAttempt(reservation, claim);
            throw exception;
        }
    }

    private void ensureImageAvailable() {
        GenerativeAiProvider activeProvider = provider.getIfUnique();
        if (!analysisProperties.image().enabled() || !imagePreparationPort.available()
                || !aiProperties.enabled() || activeProvider == null
                || !activeProvider.supportsAttachment("image/jpeg")
                || !activeProvider.supportsAttachment("image/png")) {
            throw new ApiException(HttpStatus.SERVICE_UNAVAILABLE, "IMAGE_ANALYSIS_UNAVAILABLE",
                    "Image analysis is temporarily unavailable");
        }
    }

    private ValidatedImage validateAndReadImage(MultipartFile file) {
        if (file == null || file.isEmpty()) {
            throw new ApiException(HttpStatus.UNPROCESSABLE_ENTITY, "INVALID_IMAGE", "A non-empty image is required");
        }
        String mediaType = normalizeMediaType(file.getContentType());
        if (!"image/jpeg".equals(mediaType) && !"image/png".equals(mediaType)) {
            throw new ApiException(HttpStatus.UNSUPPORTED_MEDIA_TYPE, "UNSUPPORTED_IMAGE_MEDIA_TYPE",
                    "Only JPEG and PNG images are supported");
        }
        if (file.getSize() > analysisProperties.image().maxFileSizeBytes()) {
            throw imageTooLarge();
        }
        try {
            byte[] bytes = file.getBytes();
            if (bytes.length > analysisProperties.image().maxFileSizeBytes()) {
                throw imageTooLarge();
            }
            if (!validImageSignature(bytes, mediaType)) {
                throw new ApiException(HttpStatus.UNPROCESSABLE_ENTITY, "INVALID_IMAGE",
                        "The image signature does not match its media type");
            }
            return new ValidatedImage(bytes, mediaType);
        } catch (IOException exception) {
            throw new ApiException(HttpStatus.UNPROCESSABLE_ENTITY, "INVALID_IMAGE", "The image could not be read");
        }
    }

    private void validatePreparedImage(ImagePreparationPort.PreparedImage prepared) {
        if (prepared == null || prepared.content() == null || prepared.content().length == 0
                || prepared.normalizationVersion() == null || prepared.normalizationVersion().isBlank()
                || !prepared.normalizationVersion().matches("[A-Za-z0-9._-]{1,32}")) {
            throw new ApiException(HttpStatus.UNPROCESSABLE_ENTITY, "INVALID_IMAGE",
                    "The image could not be prepared");
        }
        if (!"image/jpeg".equals(prepared.mediaType()) && !"image/png".equals(prepared.mediaType())) {
            throw new ApiException(HttpStatus.UNSUPPORTED_MEDIA_TYPE, "UNSUPPORTED_IMAGE_MEDIA_TYPE",
                    "The prepared image media type is unsupported");
        }
        if (prepared.content().length > analysisProperties.image().maxFileSizeBytes()) {
            throw imageTooLarge();
        }
        if (!validImageSignature(prepared.content(), prepared.mediaType())) {
            throw new ApiException(HttpStatus.UNPROCESSABLE_ENTITY, "INVALID_IMAGE",
                    "The prepared image signature is invalid");
        }
        if (prepared.width() <= 0 || prepared.height() <= 0
                || (long) prepared.width() * prepared.height() > analysisProperties.image().maxPixels()) {
            throw new ApiException(HttpStatus.UNPROCESSABLE_ENTITY, "IMAGE_DIMENSION_LIMIT_EXCEEDED",
                    "The image exceeds the configured dimension limit");
        }
    }

    private static boolean validImageSignature(byte[] bytes, String mediaType) {
        if ("image/jpeg".equals(mediaType)) {
            return bytes.length >= 3 && (bytes[0] & 0xff) == 0xff
                    && (bytes[1] & 0xff) == 0xd8 && (bytes[2] & 0xff) == 0xff;
        }
        if (!"image/png".equals(mediaType) || bytes.length < PNG_SIGNATURE.length) {
            return false;
        }
        for (int index = 0; index < PNG_SIGNATURE.length; index++) {
            if (bytes[index] != PNG_SIGNATURE[index]) {
                return false;
            }
        }
        return true;
    }

    private static ApiException imageTooLarge() {
        return new ApiException(HttpStatus.PAYLOAD_TOO_LARGE, "IMAGE_TOO_LARGE",
                "The image exceeds the configured size limit");
    }

    private static ApiException mapImagePreparationError(ImagePreparationException.Reason reason) {
        return switch (reason) {
            case INVALID_IMAGE -> new ApiException(HttpStatus.UNPROCESSABLE_ENTITY, "INVALID_IMAGE",
                    "The image could not be decoded");
            case IMAGE_TOO_LARGE -> imageTooLarge();
            case IMAGE_DIMENSION_LIMIT_EXCEEDED -> new ApiException(HttpStatus.UNPROCESSABLE_ENTITY,
                    "IMAGE_DIMENSION_LIMIT_EXCEEDED", "The image exceeds the configured dimension limit");
            case UNSUPPORTED_IMAGE_MEDIA_TYPE -> new ApiException(HttpStatus.UNSUPPORTED_MEDIA_TYPE,
                    "UNSUPPORTED_IMAGE_MEDIA_TYPE", "The image media type is unsupported");
            case UNAVAILABLE -> new ApiException(HttpStatus.SERVICE_UNAVAILABLE,
                    "PREPROCESSING_SERVICE_UNAVAILABLE", "Image preprocessing is temporarily unavailable");
        };
    }

    public AnalysisCreatedResponse createAudio(
            AnalysisAccessContext access, MultipartFile file, String idempotencyKey) {
        UserTermsAcceptance acceptance = access.mode() == AnalysisAccessContext.Mode.STANDARD_SESSION
                ? termsAcceptanceService.requireCurrentAcceptance(access.user().getUserId()) : null;
        ValidatedAudio audio = validateAndReadAudio(file);
        AnalysisIdempotencyService.Claim claim = idempotencyService.claimOrReplay(
                access, idempotencyKey, AnalysisInputType.AUDIO,
                idempotencyService.fingerprintFile(
                        AnalysisInputType.AUDIO, audio.mediaType(), audio.bytes()));
        if (claim.replayed()) {
            return claim.replay();
        }
        AnalysisAdmissionService.Reservation reservation = null;

        try {
            ensureAiAvailable();
            reservation = admissionService.reserve(access, AnalysisInputType.AUDIO);
            AudioTranscriptionResponse transcription;
            try {
                transcription = preprocessingClient.transcribeAudio(audio.bytes(), audio.mediaType());
            } catch (PreprocessingAudioException exception) {
                throw mapAudioError(exception.getCode());
            } catch (PreprocessingServiceUnavailableException exception) {
                throw audioUnavailable();
            }

            if (transcription.durationSeconds() > analysisProperties.audio().maxDurationSeconds()) {
                throw audioError("AUDIO_DURATION_LIMIT_EXCEEDED",
                        "The audio exceeds the configured duration limit");
            }
            String processedText = TextNormalizer.normalize(transcription.text());
            validateAudioLength(processedText);

            ObjectNode metadata = objectMapper.createObjectNode();
            metadata.put("mediaType", audio.mediaType());
            metadata.put("sizeBytes", audio.bytes().length);
            metadata.put("durationSeconds", transcription.durationSeconds());
            metadata.put("characterCount", transcription.characterCount());
            metadata.put("language", transcription.language());
            metadata.put("transcriptionMethod", transcription.transcriptionMethod());
            metadata.put("model", transcription.model());
            metadata.put("sha256", sha256(audio.bytes()));
            return admissionService.confirm(reservation, claim, access, AnalysisInputType.AUDIO,
                    transcription.text(), processedText, metadata, acceptance);
        } catch (RuntimeException exception) {
            releaseFailedAttempt(reservation, claim);
            throw exception;
        }
    }

    private void releaseFailedAttempt(
            AnalysisAdmissionService.Reservation reservation,
            AnalysisIdempotencyService.Claim claim) {
        try {
            if (reservation != null) {
                admissionService.release(reservation);
            }
        } finally {
            idempotencyService.release(claim);
        }
    }

    @Transactional(readOnly = true)
    public AnalysisResponse get(AnalysisAccessContext access, UUID analysisId) {
        Analysis analysis = (access.mode() == AnalysisAccessContext.Mode.ADMIN_JWT
                ? analysisRepository.findByAnalysisIdAndUserIdAndSessionIdIsNull(
                        analysisId, access.user().getUserId())
                : analysisRepository.findByAnalysisIdAndSessionId(
                        analysisId, access.session().getSessionId()))
                .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "ANALYSIS_NOT_FOUND",
                        "Analysis was not found"));

        AnalysisResult result = null;
        AnalysisFailureResponse failure = null;
        if (analysis.getStatus() == AnalysisStatus.COMPLETED) {
            StoredAnalysisResult stored = resultRepository.findById(analysisId)
                    .orElseThrow(() -> new IllegalStateException("Completed analysis has no result"));
            try {
                result = new AnalysisResultReader(objectMapper)
                        .read(stored.getSchemaVersion(), stored.getResultJson());
            } catch (JsonProcessingException | IllegalArgumentException exception) {
                throw new IllegalStateException("Stored analysis result is invalid", exception);
            }
        } else if (analysis.getStatus() == AnalysisStatus.FAILED) {
            failure = publicFailure(analysis.getFailureCode());
        }
        return new AnalysisResponse(analysis.getAnalysisId(), analysis.getInputType(), analysis.getStatus(),
                analysis.getCreatedAt(), analysis.getStartedAt(), analysis.getCompletedAt(), analysis.getFailedAt(),
                result, failure);
    }

    private void ensureAiAvailable() {
        if (!aiProperties.enabled() || provider.getIfUnique() == null) {
            throw new ApiException(HttpStatus.SERVICE_UNAVAILABLE, "ANALYSIS_AI_UNAVAILABLE",
                    "Analysis is temporarily unavailable");
        }
    }

    private void ensurePdfAiAvailable() {
        GenerativeAiProvider activeProvider = provider.getIfUnique();
        if (!aiProperties.enabled() || activeProvider == null) {
            throw new ApiException(HttpStatus.SERVICE_UNAVAILABLE, "ANALYSIS_AI_UNAVAILABLE",
                    "Analysis is temporarily unavailable");
        }
        if (!activeProvider.supportsAttachment("application/pdf")) {
            throw new ApiException(HttpStatus.SERVICE_UNAVAILABLE, "PDF_MULTIMODAL_PROVIDER_REQUIRED",
                    "PDF analysis requires a provider with application/pdf support");
        }
    }

    private void validateTextLength(String text) {
        int length = text == null ? 0 : text.codePointCount(0, text.length());
        if (length < analysisProperties.textMinLength() || length > analysisProperties.textMaxLength()) {
            throw new ApiException(HttpStatus.UNPROCESSABLE_ENTITY, "INVALID_ANALYSIS_DESCRIPTION",
                    "Analysis description is outside the configured limits");
        }
    }

    private void validateAudioLength(String text) {
        int length = text == null ? 0 : text.codePointCount(0, text.length());
        if (length < analysisProperties.textMinLength()) {
            throw audioError("AUDIO_TRANSCRIPTION_EMPTY",
                    "The audio did not produce enough transcribed text");
        }
        if (length > analysisProperties.textMaxLength()) {
            throw audioError("AUDIO_TEXT_TOO_LONG",
                    "The transcribed audio text exceeds the configured limit");
        }
    }

    private byte[] validateAndReadPdf(MultipartFile file) {
        if (file == null || file.isEmpty()) {
            throw pdfError("INVALID_PDF", "A non-empty PDF file is required");
        }
        if (!"application/pdf".equalsIgnoreCase(file.getContentType())) {
            throw new ApiException(HttpStatus.UNSUPPORTED_MEDIA_TYPE, "UNSUPPORTED_PDF_MEDIA_TYPE",
                    "Only application/pdf is supported");
        }
        if (file.getSize() > analysisProperties.pdf().maxFileSizeBytes()) {
            throw new ApiException(HttpStatus.PAYLOAD_TOO_LARGE, "PDF_TOO_LARGE",
                    "The PDF exceeds the configured size limit");
        }
        try {
            byte[] bytes = file.getBytes();
            if (bytes.length > analysisProperties.pdf().maxFileSizeBytes()) {
                throw new ApiException(HttpStatus.PAYLOAD_TOO_LARGE, "PDF_TOO_LARGE",
                        "The PDF exceeds the configured size limit");
            }
            if (!hasPdfSignature(bytes)) {
                throw pdfError("INVALID_PDF", "The uploaded file is not a valid PDF");
            }
            return bytes;
        } catch (IOException exception) {
            throw pdfError("INVALID_PDF", "The PDF could not be read");
        }
    }

    private static boolean hasPdfSignature(byte[] bytes) {
        if (bytes.length < PDF_SIGNATURE.length) {
            return false;
        }
        for (int index = 0; index < PDF_SIGNATURE.length; index++) {
            if (bytes[index] != PDF_SIGNATURE[index]) {
                return false;
            }
        }
        return true;
    }

    private ValidatedAudio validateAndReadAudio(MultipartFile file) {
        if (file == null || file.isEmpty()) {
            throw audioError("INVALID_AUDIO", "A non-empty audio file is required");
        }
        String mediaType = normalizeMediaType(file.getContentType());
        if (!SUPPORTED_AUDIO_MEDIA_TYPES.contains(mediaType)) {
            throw new ApiException(HttpStatus.UNSUPPORTED_MEDIA_TYPE, "UNSUPPORTED_AUDIO_MEDIA_TYPE",
                    "The audio media type is not supported");
        }
        if (file.getSize() > analysisProperties.audio().maxFileSizeBytes()) {
            throw new ApiException(HttpStatus.PAYLOAD_TOO_LARGE, "AUDIO_TOO_LARGE",
                    "The audio exceeds the configured size limit");
        }
        try {
            byte[] bytes = file.getBytes();
            if (bytes.length > analysisProperties.audio().maxFileSizeBytes()) {
                throw new ApiException(HttpStatus.PAYLOAD_TOO_LARGE, "AUDIO_TOO_LARGE",
                        "The audio exceeds the configured size limit");
            }
            return new ValidatedAudio(bytes, mediaType);
        } catch (IOException exception) {
            throw audioError("INVALID_AUDIO", "The audio could not be read");
        }
    }

    private static String normalizeMediaType(String contentType) {
        if (contentType == null) {
            return "";
        }
        int parameterStart = contentType.indexOf(';');
        String baseType = parameterStart >= 0 ? contentType.substring(0, parameterStart) : contentType;
        return baseType.trim().toLowerCase(Locale.ROOT);
    }

    private static ApiException mapPdfError(String code) {
        return switch (code) {
            case "PDF_ENCRYPTED" -> pdfError("PDF_ENCRYPTED_NOT_SUPPORTED",
                    "Encrypted or password-protected PDFs are not supported");
            case "PDF_PAGE_LIMIT_EXCEEDED" -> pdfError(code,
                    "The PDF exceeds the configured page limit");
            case "PDF_TEXT_NOT_EXTRACTABLE" -> pdfError(code,
                    "The PDF does not contain extractable text");
            case "INVALID_PDF" -> pdfError(code, "The PDF could not be read");
            case "PDF_TOO_LARGE" -> new ApiException(HttpStatus.PAYLOAD_TOO_LARGE, code,
                    "The PDF exceeds the configured size limit");
            case "UNSUPPORTED_PDF_MEDIA_TYPE" -> new ApiException(HttpStatus.UNSUPPORTED_MEDIA_TYPE, code,
                    "Only application/pdf is supported");
            default -> new ApiException(HttpStatus.SERVICE_UNAVAILABLE, "PREPROCESSING_SERVICE_UNAVAILABLE",
                    "PDF preprocessing is temporarily unavailable");
        };
    }

    private static ApiException pdfError(String code, String message) {
        return new ApiException(HttpStatus.UNPROCESSABLE_ENTITY, code, message);
    }

    private static ApiException mapAudioError(String code) {
        return switch (code) {
            case "AUDIO_TOO_LARGE" -> new ApiException(HttpStatus.PAYLOAD_TOO_LARGE, code,
                    "The audio exceeds the configured size limit");
            case "UNSUPPORTED_AUDIO_MEDIA_TYPE" -> new ApiException(HttpStatus.UNSUPPORTED_MEDIA_TYPE, code,
                    "The audio media type is not supported");
            case "INVALID_AUDIO" -> audioError(code, "The audio could not be decoded");
            case "AUDIO_DURATION_LIMIT_EXCEEDED" -> audioError(code,
                    "The audio exceeds the configured duration limit");
            case "AUDIO_TRANSCRIPTION_EMPTY" -> audioError(code,
                    "The audio did not produce enough transcribed text");
            case "AUDIO_MODEL_NOT_READY", "AUDIO_TRANSCRIPTION_ERROR" -> audioUnavailable();
            default -> audioUnavailable();
        };
    }

    private static ApiException audioUnavailable() {
        return new ApiException(HttpStatus.SERVICE_UNAVAILABLE, "AUDIO_TRANSCRIPTION_UNAVAILABLE",
                "Audio transcription is temporarily unavailable");
    }

    private static ApiException audioError(String code, String message) {
        return new ApiException(HttpStatus.UNPROCESSABLE_ENTITY, code, message);
    }

    private static String sha256(byte[] bytes) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
        } catch (NoSuchAlgorithmException exception) {
            throw new IllegalStateException("SHA-256 is unavailable", exception);
        }
    }

    private static AnalysisFailureResponse publicFailure(String internalCode) {
        AnalysisFailureCode code;
        try {
            code = AnalysisFailureCode.valueOf(internalCode);
        } catch (RuntimeException exception) {
            return new AnalysisFailureResponse("ANALYSIS_INTERNAL_ERROR", PUBLIC_TEMPORARY_MESSAGE);
        }
        return switch (code) {
            case AI_TIMEOUT, AI_RATE_LIMITED, AI_PROVIDER_UNAVAILABLE, AI_PROVIDER_ERROR ->
                    new AnalysisFailureResponse(PUBLIC_TEMPORARY_CODE, PUBLIC_TEMPORARY_MESSAGE);
            case AI_INVALID_RESPONSE -> new AnalysisFailureResponse(
                    "ANALYSIS_INVALID_RESULT", "El proveedor devolvió un resultado que no pudo ser validado.");
            case AI_CONTENT_BLOCKED -> new AnalysisFailureResponse(
                    "ANALYSIS_CONTENT_RESTRICTED",
                    "No fue posible completar el análisis porque el servicio de inteligencia artificial restringió el procesamiento de esta solicitud. Puedes revisar su contenido o consultar los canales oficiales de orientación.");
            case AI_AUTHENTICATION, AI_INVALID_REQUEST -> new AnalysisFailureResponse(
                    "ANALYSIS_CONFIGURATION_ERROR", "El análisis no está disponible por un problema de configuración.");
            case PDF_DOCUMENT_UNAVAILABLE -> new AnalysisFailureResponse(
                    "ANALYSIS_DOCUMENT_UNAVAILABLE", "El documento PDF original no está disponible para el análisis.");
            case IMAGE_DOCUMENT_UNAVAILABLE -> new AnalysisFailureResponse(
                    "ANALYSIS_DOCUMENT_UNAVAILABLE", "El documento no está disponible para el análisis.");
            case WORKER_PROCESSING_ERROR -> new AnalysisFailureResponse(
                    "ANALYSIS_INTERNAL_ERROR", PUBLIC_TEMPORARY_MESSAGE);
        };
    }

    private record ValidatedAudio(byte[] bytes, String mediaType) {
    }

    private record ValidatedImage(byte[] bytes, String mediaType) {
    }
}
