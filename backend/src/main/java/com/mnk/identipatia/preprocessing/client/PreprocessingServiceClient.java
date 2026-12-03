package com.mnk.identipatia.preprocessing.client;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.JsonNode;
import com.mnk.identipatia.analysis.service.ImagePreparationException;
import com.mnk.identipatia.analysis.service.ImagePreparationPort;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.util.MultiValueMap;
import org.springframework.web.client.RestClientResponseException;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;

import java.io.IOException;
import java.io.InputStream;
import java.io.ByteArrayInputStream;
import java.util.regex.Pattern;
import java.util.Set;
import javax.imageio.ImageIO;
import javax.imageio.stream.MemoryCacheImageInputStream;

/**
 * Internal Java-to-Python client. It is intentionally not exposed through a public controller.
 */
public class PreprocessingServiceClient {
    private static final Set<String> CONTROLLED_PDF_CODES = Set.of(
            "INVALID_PDF",
            "PDF_ENCRYPTED",
            "PDF_PAGE_LIMIT_EXCEEDED",
            "PDF_TEXT_NOT_EXTRACTABLE",
            "PDF_TOO_LARGE",
            "UNSUPPORTED_PDF_MEDIA_TYPE");
    private static final Set<String> CONTROLLED_AUDIO_CODES = Set.of(
            "AUDIO_TOO_LARGE",
            "UNSUPPORTED_AUDIO_MEDIA_TYPE",
            "INVALID_AUDIO",
            "AUDIO_DURATION_LIMIT_EXCEEDED",
            "AUDIO_TRANSCRIPTION_EMPTY",
            "AUDIO_MODEL_NOT_READY",
            "AUDIO_TRANSCRIPTION_ERROR");

    private final RestClient pdfRestClient;
    private final RestClient audioRestClient;
    private final RestClient imageRestClient;
    private final ObjectMapper objectMapper;

    public PreprocessingServiceClient(
            RestClient pdfRestClient,
            RestClient audioRestClient,
            ObjectMapper objectMapper) {
        this(pdfRestClient, audioRestClient, pdfRestClient, objectMapper);
    }

    public PreprocessingServiceClient(
            RestClient pdfRestClient,
            RestClient audioRestClient,
            RestClient imageRestClient,
            ObjectMapper objectMapper) {
        this.pdfRestClient = pdfRestClient;
        this.audioRestClient = audioRestClient;
        this.imageRestClient = imageRestClient;
        this.objectMapper = objectMapper;
    }

    public ImagePreparationPort.PreparedImage normalizeImage(byte[] bytes, String mediaType,
            long maxOutputBytes) {
        if (!("image/jpeg".equals(mediaType) || "image/png".equals(mediaType))
                || bytes == null || bytes.length == 0 || maxOutputBytes <= 0) {
            throw new ImagePreparationException(ImagePreparationException.Reason.INVALID_IMAGE);
        }
        ByteArrayResource resource = new ByteArrayResource(bytes) {
            @Override
            public String getFilename() {
                return "image/jpeg".equals(mediaType) ? "image.jpg" : "image.png";
            }
        };
        HttpHeaders partHeaders = new HttpHeaders();
        partHeaders.setContentType(MediaType.parseMediaType(mediaType));
        MultiValueMap<String, Object> body = new LinkedMultiValueMap<>();
        body.add("file", new HttpEntity<>(resource, partHeaders));
        try {
            return imageRestClient.post().uri("/v1/image/normalize")
                    .contentType(MediaType.MULTIPART_FORM_DATA).body(body)
                    .exchange((request, response) -> {
                        if (response.getStatusCode().value() != 200) {
                            throw imageError(response.getStatusCode().value(), response.getBody());
                        }
                        HttpHeaders headers = response.getHeaders();
                        if (!mediaType.equals(singleHeader(headers, HttpHeaders.CONTENT_TYPE))) {
                            throw new ImagePreparationException(
                                    ImagePreparationException.Reason.INVALID_IMAGE);
                        }
                        long declaredLength = declaredLength(headers);
                        if (declaredLength > maxOutputBytes) {
                            throw new ImagePreparationException(
                                    ImagePreparationException.Reason.IMAGE_TOO_LARGE);
                        }
                        int width = positiveInt(headers, "X-Image-Width");
                        int height = positiveInt(headers, "X-Image-Height");
                        String version = singleHeader(headers, "X-Image-Normalization-Version");
                        if (!Pattern.matches("[A-Za-z0-9._-]{1,32}", version)) {
                            throw new ImagePreparationException(
                                    ImagePreparationException.Reason.INVALID_IMAGE);
                        }
                        byte[] content = response.getBody().readNBytes(
                                Math.toIntExact(Math.min(maxOutputBytes, Integer.MAX_VALUE - 1)) + 1);
                        if (content.length > maxOutputBytes) {
                            throw new ImagePreparationException(
                                    ImagePreparationException.Reason.IMAGE_TOO_LARGE);
                        }
                        if (content.length == 0 || declaredLength > 0 && content.length != declaredLength) {
                            throw new ImagePreparationException(
                                    ImagePreparationException.Reason.INVALID_IMAGE);
                        }
                        validateImageDimensions(content, mediaType, width, height);
                        return new ImagePreparationPort.PreparedImage(
                                content, mediaType, width, height, version);
                    });
        } catch (ImagePreparationException exception) {
            throw exception;
        } catch (RestClientException exception) {
            throw new ImagePreparationException(ImagePreparationException.Reason.UNAVAILABLE);
        } catch (RuntimeException exception) {
            throw new ImagePreparationException(ImagePreparationException.Reason.UNAVAILABLE);
        }
    }

    private ImagePreparationException imageError(int status, InputStream body) throws IOException {
        try {
            byte[] payload = body.readNBytes(1025);
            if (payload.length > 1024) {
                return new ImagePreparationException(ImagePreparationException.Reason.UNAVAILABLE);
            }
            JsonNode error = objectMapper.readTree(payload);
            String code = error.path("code").asText();
            ImagePreparationException.Reason reason = switch (code) {
                case "IMAGE_TOO_LARGE" -> status == 413
                        ? ImagePreparationException.Reason.IMAGE_TOO_LARGE : null;
                case "UNSUPPORTED_IMAGE_MEDIA_TYPE" -> status == 415
                        ? ImagePreparationException.Reason.UNSUPPORTED_IMAGE_MEDIA_TYPE : null;
                case "INVALID_IMAGE" -> status == 422
                        ? ImagePreparationException.Reason.INVALID_IMAGE : null;
                case "IMAGE_DIMENSION_LIMIT_EXCEEDED" -> status == 422
                        ? ImagePreparationException.Reason.IMAGE_DIMENSION_LIMIT_EXCEEDED : null;
                default -> null;
            };
            return new ImagePreparationException(
                    reason == null ? ImagePreparationException.Reason.UNAVAILABLE : reason);
        } catch (RuntimeException exception) {
            return new ImagePreparationException(ImagePreparationException.Reason.UNAVAILABLE);
        }
    }

    private static int positiveInt(HttpHeaders headers, String key) {
        try {
            int value = Integer.parseInt(singleHeader(headers, key));
            if (value > 0) {
                return value;
            }
        } catch (NumberFormatException ignored) {
            // Invalid provider metadata is rejected below.
        }
        throw new ImagePreparationException(ImagePreparationException.Reason.INVALID_IMAGE);
    }

    private static long declaredLength(HttpHeaders headers) {
        var values = headers.get(HttpHeaders.CONTENT_LENGTH);
        if (values == null) {
            return -1;
        }
        if (values.size() != 1) {
            throw new ImagePreparationException(ImagePreparationException.Reason.INVALID_IMAGE);
        }
        try {
            long length = Long.parseLong(values.get(0));
            if (length > 0) {
                return length;
            }
        } catch (NumberFormatException ignored) {
            // Invalid provider metadata is rejected below.
        }
        throw new ImagePreparationException(ImagePreparationException.Reason.INVALID_IMAGE);
    }

    private static void validateImageDimensions(byte[] content, String mediaType, int width, int height) {
        try (var stream = new MemoryCacheImageInputStream(new ByteArrayInputStream(content))) {
            var readers = ImageIO.getImageReaders(stream);
            if (!readers.hasNext()) {
                throw new ImagePreparationException(ImagePreparationException.Reason.INVALID_IMAGE);
            }
            var reader = readers.next();
            try {
                reader.setInput(stream);
                String format = "image/png".equals(mediaType) ? "png" : "jpeg";
                if (!format.equalsIgnoreCase(reader.getFormatName())
                        || reader.getWidth(0) != width || reader.getHeight(0) != height) {
                    throw new ImagePreparationException(ImagePreparationException.Reason.INVALID_IMAGE);
                }
            } finally {
                reader.dispose();
            }
        } catch (IOException | RuntimeException exception) {
            if (exception instanceof ImagePreparationException imageException) {
                throw imageException;
            }
            throw new ImagePreparationException(ImagePreparationException.Reason.INVALID_IMAGE);
        }
    }

    private static String singleHeader(HttpHeaders headers, String key) {
        var values = headers.get(key);
        if (values == null || values.size() != 1) {
            throw new ImagePreparationException(ImagePreparationException.Reason.INVALID_IMAGE);
        }
        return values.get(0);
    }

    public PreprocessingHealthResponse health() {
        try {
            PreprocessingHealthResponse response = pdfRestClient.get()
                    .uri("/health")
                    .retrieve()
                    .body(PreprocessingHealthResponse.class);
            if (response == null || !response.isValid()) {
                throw new PreprocessingServiceUnavailableException(
                        "Preprocessing service returned an invalid health response");
            }
            return response;
        } catch (PreprocessingServiceUnavailableException exception) {
            throw exception;
        } catch (RestClientException exception) {
            throw new PreprocessingServiceUnavailableException(
                    "Preprocessing service health check failed", exception);
        }
    }

    public PdfExtractionResponse extractPdf(byte[] pdfBytes) {
        return postPdf(pdfBytes, "/v1/pdf/extract", PdfExtractionResponse.class,
                "PDF extraction");
    }

    public PdfInspectionResponse inspectPdf(byte[] pdfBytes) {
        return postPdf(pdfBytes, "/v1/pdf/inspect", PdfInspectionResponse.class,
                "PDF inspection");
    }

    private <T> T postPdf(byte[] pdfBytes, String uri, Class<T> responseType, String operation) {
        ByteArrayResource resource = new ByteArrayResource(pdfBytes) {
            @Override
            public String getFilename() {
                return "document.pdf";
            }
        };
        HttpHeaders partHeaders = new HttpHeaders();
        partHeaders.setContentType(MediaType.APPLICATION_PDF);
        MultiValueMap<String, Object> body = new LinkedMultiValueMap<>();
        body.add("file", new HttpEntity<>(resource, partHeaders));

        try {
            T response = pdfRestClient.post()
                    .uri(uri)
                    .contentType(MediaType.MULTIPART_FORM_DATA)
                    .body(body)
                    .retrieve()
                    .body(responseType);
            boolean valid = response instanceof PdfExtractionResponse extraction && extraction.isValid()
                    || response instanceof PdfInspectionResponse inspection && inspection.isValid();
            if (response == null || !valid) {
                throw new PreprocessingServiceUnavailableException(
                        "Preprocessing service returned an invalid " + operation + " response");
            }
            return response;
        } catch (PreprocessingServiceUnavailableException exception) {
            throw exception;
        } catch (RestClientResponseException exception) {
            if (exception.getStatusCode().is4xxClientError()) {
                throw controlledPdfError(exception);
            }
            throw new PreprocessingServiceUnavailableException(
                    "Preprocessing service " + operation + " failed", exception);
        } catch (RestClientException exception) {
            throw new PreprocessingServiceUnavailableException(
                    "Preprocessing service " + operation + " failed", exception);
        }
    }

    public AudioTranscriptionResponse transcribeAudio(byte[] audioBytes, String mediaType) {
        ByteArrayResource resource = new ByteArrayResource(audioBytes) {
            @Override
            public String getFilename() {
                return "audio";
            }
        };
        HttpHeaders partHeaders = new HttpHeaders();
        partHeaders.setContentType(MediaType.parseMediaType(mediaType));
        MultiValueMap<String, Object> body = new LinkedMultiValueMap<>();
        body.add("file", new HttpEntity<>(resource, partHeaders));

        try {
            AudioTranscriptionResponse response = audioRestClient.post()
                    .uri("/v1/audio/transcribe")
                    .contentType(MediaType.MULTIPART_FORM_DATA)
                    .body(body)
                    .retrieve()
                    .body(AudioTranscriptionResponse.class);
            if (response == null || !response.isValid()) {
                throw new PreprocessingServiceUnavailableException(
                        "Preprocessing service returned an invalid audio transcription response");
            }
            return response;
        } catch (PreprocessingServiceUnavailableException exception) {
            throw exception;
        } catch (RestClientResponseException exception) {
            if (exception.getStatusCode().is4xxClientError()
                    || exception.getStatusCode().value() == 503) {
                throw controlledAudioError(exception);
            }
            throw new PreprocessingServiceUnavailableException(
                    "Preprocessing service audio transcription failed", exception);
        } catch (RestClientException exception) {
            throw new PreprocessingServiceUnavailableException(
                    "Preprocessing service audio transcription failed", exception);
        }
    }

    private RuntimeException controlledPdfError(RestClientResponseException exception) {
        try {
            PdfExtractionErrorResponse response = objectMapper.readValue(
                    exception.getResponseBodyAsByteArray(), PdfExtractionErrorResponse.class);
            if (response != null && CONTROLLED_PDF_CODES.contains(response.code())) {
                return new PreprocessingPdfException(response.code());
            }
        } catch (IOException ignored) {
            // An invalid error payload is treated as service unavailability below.
        }
        return new PreprocessingServiceUnavailableException(
                "Preprocessing service returned an invalid PDF error response", exception);
    }

    private RuntimeException controlledAudioError(RestClientResponseException exception) {
        try {
            AudioTranscriptionErrorResponse response = objectMapper.readValue(
                    exception.getResponseBodyAsByteArray(), AudioTranscriptionErrorResponse.class);
            if (response != null && CONTROLLED_AUDIO_CODES.contains(response.code())) {
                return new PreprocessingAudioException(response.code());
            }
        } catch (IOException ignored) {
            // An invalid error payload is treated as service unavailability below.
        }
        return new PreprocessingServiceUnavailableException(
                "Preprocessing service returned an invalid audio error response", exception);
    }
}
