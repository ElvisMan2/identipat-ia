package com.mnk.identipatia.preprocessing.client;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.mnk.identipatia.analysis.service.ImagePreparationException;
import com.mnk.identipatia.analysis.service.ImagePreparationPort;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;
import java.io.IOException;
import java.io.ByteArrayOutputStream;
import java.awt.image.BufferedImage;
import javax.imageio.ImageIO;
import java.net.InetSocketAddress;
import java.time.Duration;
import com.sun.net.httpserver.HttpServer;
import org.springframework.http.client.SimpleClientHttpRequestFactory;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withServerError;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withStatus;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withException;
import static org.springframework.http.HttpMethod.GET;
import static org.springframework.http.HttpMethod.POST;

class PreprocessingServiceClientTest {

    private MockRestServiceServer server;
    private PreprocessingServiceClient client;

    @BeforeEach
    void setUp() {
        RestClient.Builder builder = RestClient.builder().baseUrl("http://preprocessing.test");
        server = MockRestServiceServer.bindTo(builder).build();
        RestClient restClient = builder.build();
        client = new PreprocessingServiceClient(restClient, restClient, new ObjectMapper());
    }

    @Test
    void imageNormalizationReadsBinaryAndTechnicalHeaders() {
        byte[] normalized = png(2, 3);
        HttpHeaders headers = imageHeaders(2, 3);
        server.expect(requestTo("http://preprocessing.test/v1/image/normalize"))
                .andExpect(method(POST))
                .andExpect(request -> {
                    assertThat(request.getHeaders().getContentType().toString())
                            .startsWith("multipart/form-data");
                    assertThat(request.getBody().toString()).isNotEmpty();
                })
                .andRespond(withSuccess(normalized, MediaType.IMAGE_PNG).headers(headers));
        ImagePreparationPort.PreparedImage result = client.normalizeImage(
                normalized, "image/png", 100);
        assertThat(result.content()).isEqualTo(normalized);
        assertThat(result.mediaType()).isEqualTo("image/png");
        assertThat(result.width()).isEqualTo(2);
        assertThat(result.height()).isEqualTo(3);
        assertThat(result.normalizationVersion()).isEqualTo("pillow-v1");
        server.verify();
    }

    @Test
    void imageNormalizationRejectsDimensionsContradictingDecodedImageAndDuplicateHeaders() {
        byte[] content = png(2, 3);
        server.expect(requestTo("http://preprocessing.test/v1/image/normalize"))
                .andRespond(withSuccess(content, MediaType.IMAGE_PNG).headers(imageHeaders(3, 2)));
        HttpHeaders duplicated = imageHeaders(2, 3);
        duplicated.add(HttpHeaders.CONTENT_TYPE, "image/jpeg");
        server.expect(requestTo("http://preprocessing.test/v1/image/normalize"))
                .andRespond(withSuccess(content, MediaType.IMAGE_PNG).headers(duplicated));
        for (int index = 0; index < 2; index++) {
            assertThatThrownBy(() -> client.normalizeImage(content, "image/png", 1000))
                    .isInstanceOf(ImagePreparationException.class)
                    .extracting("reason").isEqualTo(ImagePreparationException.Reason.INVALID_IMAGE);
        }
    }

    @Test
    void imageNormalizationRejectsOversizedAndInvalidHeaders() {
        byte[] content = {(byte) 0x89, 'P', 'N', 'G', 13, 10, 26, 10};
        server.expect(requestTo("http://preprocessing.test/v1/image/normalize"))
                .andRespond(withSuccess(content, MediaType.IMAGE_PNG).headers(imageHeaders(2, 3)));
        HttpHeaders invalid = imageHeaders(0, 3);
        server.expect(requestTo("http://preprocessing.test/v1/image/normalize"))
                .andRespond(withSuccess(content, MediaType.IMAGE_PNG).headers(invalid));
        assertThatThrownBy(() -> client.normalizeImage(content, "image/png", 4))
                .isInstanceOf(ImagePreparationException.class)
                .extracting("reason").isEqualTo(ImagePreparationException.Reason.IMAGE_TOO_LARGE);
        assertThatThrownBy(() -> client.normalizeImage(content, "image/png", 100))
                .isInstanceOf(ImagePreparationException.class)
                .extracting("reason").isEqualTo(ImagePreparationException.Reason.INVALID_IMAGE);
    }

    @Test
    void imageNormalizationMapsControlledErrors() {
        String[] codes = {"IMAGE_TOO_LARGE", "UNSUPPORTED_IMAGE_MEDIA_TYPE",
                "INVALID_IMAGE", "IMAGE_DIMENSION_LIMIT_EXCEEDED", "PREPROCESSING_SERVICE_UNAVAILABLE"};
        HttpStatus[] statuses = {HttpStatus.PAYLOAD_TOO_LARGE, HttpStatus.UNSUPPORTED_MEDIA_TYPE,
                HttpStatus.UNPROCESSABLE_ENTITY, HttpStatus.UNPROCESSABLE_ENTITY,
                HttpStatus.SERVICE_UNAVAILABLE};
        ImagePreparationException.Reason[] reasons = {
                ImagePreparationException.Reason.IMAGE_TOO_LARGE,
                ImagePreparationException.Reason.UNSUPPORTED_IMAGE_MEDIA_TYPE,
                ImagePreparationException.Reason.INVALID_IMAGE,
                ImagePreparationException.Reason.IMAGE_DIMENSION_LIMIT_EXCEEDED,
                ImagePreparationException.Reason.UNAVAILABLE};
        for (int index = 0; index < codes.length; index++) {
            server.expect(requestTo("http://preprocessing.test/v1/image/normalize"))
                    .andRespond(withStatus(statuses[index]).contentType(MediaType.APPLICATION_JSON)
                            .body("{\"code\":\"" + codes[index] + "\",\"message\":\"safe\"}"));
        }
        for (int index = 0; index < codes.length; index++) {
            assertThatThrownBy(() -> client.normalizeImage(new byte[] {1}, "image/png", 100))
                    .isInstanceOf(ImagePreparationException.class)
                    .extracting("reason").isEqualTo(reasons[index]);
        }
    }

    @Test
    void imageNormalizationRejectsWrongMimeIncompleteBodyAndTransportFailure() {
        byte[] content = {(byte) 0x89, 'P', 'N', 'G', 13, 10, 26, 10};
        server.expect(requestTo("http://preprocessing.test/v1/image/normalize"))
                .andRespond(withSuccess(content, MediaType.IMAGE_JPEG).headers(imageHeaders(2, 3)));
        HttpHeaders incomplete = imageHeaders(2, 3);
        incomplete.setContentLength(content.length + 1);
        server.expect(requestTo("http://preprocessing.test/v1/image/normalize"))
                .andRespond(withSuccess(content, MediaType.IMAGE_PNG).headers(incomplete));
        server.expect(requestTo("http://preprocessing.test/v1/image/normalize"))
                .andRespond(withException(new IOException("synthetic transport failure")));
        for (ImagePreparationException.Reason expected : new ImagePreparationException.Reason[] {
                ImagePreparationException.Reason.INVALID_IMAGE,
                ImagePreparationException.Reason.INVALID_IMAGE,
                ImagePreparationException.Reason.UNAVAILABLE}) {
            assertThatThrownBy(() -> client.normalizeImage(content, "image/png", 100))
                    .isInstanceOf(ImagePreparationException.class)
                    .extracting("reason").isEqualTo(expected);
        }
    }

    @Test
    void imageNormalizationTimesOutWithControlledUnavailableError() throws Exception {
        HttpServer slow = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        slow.createContext("/v1/image/normalize", exchange -> {
            try {
                Thread.sleep(300);
                exchange.sendResponseHeaders(503, -1);
            } catch (InterruptedException ignored) {
                Thread.currentThread().interrupt();
            } finally {
                exchange.close();
            }
        });
        slow.start();
        try {
            SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
            factory.setConnectTimeout(Duration.ofSeconds(1));
            factory.setReadTimeout(Duration.ofMillis(50));
            RestClient timeoutClient = RestClient.builder()
                    .baseUrl("http://127.0.0.1:" + slow.getAddress().getPort())
                    .requestFactory(factory).build();
            PreprocessingServiceClient subject = new PreprocessingServiceClient(
                    timeoutClient, timeoutClient, timeoutClient, new ObjectMapper());
            assertThatThrownBy(() -> subject.normalizeImage(new byte[] {1}, "image/png", 100))
                    .isInstanceOf(ImagePreparationException.class)
                    .extracting("reason").isEqualTo(ImagePreparationException.Reason.UNAVAILABLE);
        } finally {
            slow.stop(0);
        }
    }

    private static HttpHeaders imageHeaders(int width, int height) {
        HttpHeaders headers = new HttpHeaders();
        headers.add("X-Image-Width", String.valueOf(width));
        headers.add("X-Image-Height", String.valueOf(height));
        headers.add("X-Image-Normalization-Version", "pillow-v1");
        return headers;
    }

    private static byte[] png(int width, int height) {
        try {
            ByteArrayOutputStream output = new ByteArrayOutputStream();
            ImageIO.write(new BufferedImage(width, height, BufferedImage.TYPE_INT_ARGB), "png", output);
            return output.toByteArray();
        } catch (IOException exception) {
            throw new AssertionError(exception);
        }
    }

    @Test
    void healthCallsConfiguredBaseUrlAndDeserializesResponse() {
        server.expect(requestTo("http://preprocessing.test/health"))
                .andExpect(method(GET))
                .andRespond(withSuccess("""
                        {"status":"UP","service":"preprocessing-service","version":"0.1.0"}
                        """, MediaType.APPLICATION_JSON));

        PreprocessingHealthResponse response = client.health();

        assertThat(response.status()).isEqualTo("UP");
        assertThat(response.service()).isEqualTo("preprocessing-service");
        assertThat(response.version()).isEqualTo("0.1.0");
        server.verify();
    }

    @Test
    void healthConvertsServerFailureToControlledException() {
        server.expect(requestTo("http://preprocessing.test/health"))
                .andExpect(method(GET))
                .andRespond(withServerError());

        assertThatThrownBy(() -> client.health())
                .isInstanceOf(PreprocessingServiceUnavailableException.class)
                .hasMessage("Preprocessing service health check failed");
        server.verify();
    }

    @Test
    void healthRejectsInvalidResponse() {
        server.expect(requestTo("http://preprocessing.test/health"))
                .andRespond(withSuccess("""
                        {"status":"UP","service":"unexpected"}
                        """, MediaType.APPLICATION_JSON));

        assertThatThrownBy(() -> client.health())
                .isInstanceOf(PreprocessingServiceUnavailableException.class)
                .hasMessage("Preprocessing service returned an invalid health response");
        server.verify();
    }

    @Test
    void extractPdfSendsMultipartAndDeserializesStableResponse() {
        server.expect(requestTo("http://preprocessing.test/v1/pdf/extract"))
                .andExpect(method(POST))
                .andRespond(withSuccess("""
                        {"text":"Texto extraído suficientemente largo","pageCount":2,
                         "characterCount":36,"extractionMethod":"TEXT_LAYER"}
                        """, MediaType.APPLICATION_JSON));

        PdfExtractionResponse response = client.extractPdf("%PDF-test".getBytes());

        assertThat(response.pageCount()).isEqualTo(2);
        assertThat(response.text()).isEqualTo("Texto extraído suficientemente largo");
        server.verify();
    }

    @Test
    void inspectPdfAcceptsMetadataForDocumentWithoutTextLayer() {
        server.expect(requestTo("http://preprocessing.test/v1/pdf/inspect"))
                .andExpect(method(POST))
                .andRespond(withSuccess("""
                        {"pageCount":1,"hasTextLayer":false,
                         "characterCount":0,"extractionMethod":"NONE"}
                        """, MediaType.APPLICATION_JSON));

        PdfInspectionResponse response = client.inspectPdf("%PDF-scan".getBytes());

        assertThat(response.pageCount()).isEqualTo(1);
        assertThat(response.hasTextLayer()).isFalse();
        assertThat(response.characterCount()).isZero();
        server.verify();
    }

    @Test
    void extractPdfMapsControlledClientErrorWithoutLeakingMessage() {
        server.expect(requestTo("http://preprocessing.test/v1/pdf/extract"))
                .andRespond(withStatus(org.springframework.http.HttpStatus.UNPROCESSABLE_ENTITY)
                        .contentType(MediaType.APPLICATION_JSON)
                        .body("{\"code\":\"PDF_ENCRYPTED\",\"message\":\"internal detail\"}"));

        assertThatThrownBy(() -> client.extractPdf("%PDF-test".getBytes()))
                .isInstanceOf(PreprocessingPdfException.class)
                .extracting(exception -> ((PreprocessingPdfException) exception).getCode())
                .isEqualTo("PDF_ENCRYPTED");
        server.verify();
    }

    @Test
    void extractPdfMapsServerFailureToUnavailable() {
        server.expect(requestTo("http://preprocessing.test/v1/pdf/extract"))
                .andRespond(withServerError());

        assertThatThrownBy(() -> client.extractPdf("%PDF-test".getBytes()))
                .isInstanceOf(PreprocessingServiceUnavailableException.class);
        server.verify();
    }

    @Test
    void transcribeAudioSendsMultipartAndDeserializesStableResponse() {
        server.expect(requestTo("http://preprocessing.test/v1/audio/transcribe"))
                .andExpect(method(POST))
                .andRespond(withSuccess("""
                        {"text":"Descripción hablada suficientemente extensa","durationSeconds":2.5,
                         "characterCount":43,"language":"es",
                         "transcriptionMethod":"FASTER_WHISPER","model":"base"}
                        """, MediaType.APPLICATION_JSON));

        AudioTranscriptionResponse response = client.transcribeAudio(
                "audio".getBytes(), "audio/webm");

        assertThat(response.durationSeconds()).isEqualTo(2.5);
        assertThat(response.model()).isEqualTo("base");
        server.verify();
    }

    @Test
    void transcribeAudioMapsControlledErrorWithoutLeakingMessage() {
        server.expect(requestTo("http://preprocessing.test/v1/audio/transcribe"))
                .andRespond(withStatus(org.springframework.http.HttpStatus.UNPROCESSABLE_ENTITY)
                        .contentType(MediaType.APPLICATION_JSON)
                        .body("{\"code\":\"INVALID_AUDIO\",\"message\":\"decoder internals\"}"));

        assertThatThrownBy(() -> client.transcribeAudio("audio".getBytes(), "audio/wav"))
                .isInstanceOf(PreprocessingAudioException.class)
                .extracting(exception -> ((PreprocessingAudioException) exception).getCode())
                .isEqualTo("INVALID_AUDIO");
        server.verify();
    }

    @Test
    void transcribeAudioMapsModelNotReadyAndServerFailure() {
        server.expect(requestTo("http://preprocessing.test/v1/audio/transcribe"))
                .andRespond(withStatus(org.springframework.http.HttpStatus.SERVICE_UNAVAILABLE)
                        .contentType(MediaType.APPLICATION_JSON)
                        .body("{\"code\":\"AUDIO_MODEL_NOT_READY\",\"message\":\"not ready\"}"));

        assertThatThrownBy(() -> client.transcribeAudio("audio".getBytes(), "audio/ogg"))
                .isInstanceOf(PreprocessingAudioException.class)
                .extracting(exception -> ((PreprocessingAudioException) exception).getCode())
                .isEqualTo("AUDIO_MODEL_NOT_READY");
        server.verify();
    }
}
