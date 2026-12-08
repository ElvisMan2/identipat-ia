package com.mnk.identipatia.analysis.controller;

import com.mnk.identipatia.analysis.config.AnalysisProperties;
import com.mnk.identipatia.analysis.config.AnalysisAdmissionProperties;
import com.mnk.identipatia.analysis.dto.AnalysisCreatedResponse;
import com.mnk.identipatia.analysis.dto.AnalysisResponse;
import com.mnk.identipatia.analysis.dto.PdfLimitsResponse;
import com.mnk.identipatia.analysis.dto.TextAnalysisRequest;
import com.mnk.identipatia.analysis.service.AnalysisAccessResolver;
import com.mnk.identipatia.analysis.service.AnalysisApplicationService;
import com.mnk.identipatia.config.OpenApiConfig;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.responses.ApiResponses;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestPart;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

import java.net.URI;
import java.util.List;
import java.util.UUID;

@RestController
@RequestMapping("/analyses")
@Tag(name = "Analyses", description = "Análisis asíncrono con acceso STANDARD por sesión o ADMIN por JWT.")
public class AnalysisController {
    private final AnalysisApplicationService service;
    private final AnalysisAccessResolver accessResolver;
    private final AnalysisProperties properties;
    private final AnalysisAdmissionProperties admissionProperties;

    public AnalysisController(AnalysisApplicationService service, AnalysisAccessResolver accessResolver,
            AnalysisProperties properties, AnalysisAdmissionProperties admissionProperties) {
        this.service = service;
        this.accessResolver = accessResolver;
        this.properties = properties;
        this.admissionProperties = admissionProperties;
    }

    @PostMapping("/text")
    @Operation(summary = "Crear análisis de texto",
            description = "STANDARD requiere sesión activa, consentimiento vigente y CSRF. ADMIN requiere Bearer JWT y no usa sesión ni consentimiento STANDARD. Idempotency-Key acepta un UUID v4 opcional durante la transición; un replay idéntico devuelve el mismo 202 durante 48 horas. Persiste antes de responder y nunca espera al LLM.",
            security = {
                    @SecurityRequirement(name = OpenApiConfig.STANDARD_SESSION),
                    @SecurityRequirement(name = OpenApiConfig.BEARER_AUTH)
            })
    @ApiResponses({
            @ApiResponse(responseCode = "202", description = "Análisis recibido"),
            @ApiResponse(responseCode = "400", description = "INVALID_IDEMPOTENCY_KEY o clave requerida por configuración"),
            @ApiResponse(responseCode = "401", description = "Sesión STANDARD o Bearer ADMIN inválido"),
            @ApiResponse(responseCode = "403", description = "CSRF STANDARD inválido"),
            @ApiResponse(responseCode = "409", description = "Consentimiento pendiente, clave en progreso o conflicto de payload"),
            @ApiResponse(responseCode = "429", description = "Cuota o análisis activo STANDARD"),
            @ApiResponse(responseCode = "422", description = "Descripción fuera de límites"),
            @ApiResponse(responseCode = "503", description = "IA no disponible para nuevas consultas")
    })
    public ResponseEntity<AnalysisCreatedResponse> createText(
            @RequestBody TextAnalysisRequest body,
            @RequestHeader(name = "Idempotency-Key", required = false) String idempotencyKey,
            HttpServletRequest request,
            Authentication authentication) {
        AnalysisCreatedResponse created = service.createText(
                accessResolver.resolve(request, authentication),
                body == null ? null : body.description(), idempotencyKey);
        return accepted(created);
    }

    @GetMapping("/pdf/limits")
    @Operation(summary = "Consultar límites configurados para análisis",
            description = "Devuelve los límites de PDF y de admisión aplicados por el backend para STANDARD y ADMIN.")
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "Límites configurados para PDF")
    })
    public ResponseEntity<PdfLimitsResponse> getPdfLimits() {
        AnalysisProperties.Pdf pdf = properties.pdf();
        return ResponseEntity.ok(new PdfLimitsResponse(
                pdf.maxFileSizeBytes(),
                pdf.maxPages(),
                admissionProperties.standardMaxPerHour(),
                admissionProperties.standardMaxPer24Hours(),
                admissionProperties.standardAudioMaxPer24Hours(),
                admissionProperties.standardMaxActive(),
                admissionProperties.globalMaxActive(),
                admissionProperties.audioMaxPreprocessing()));
    }

    @PostMapping(value = "/pdf", consumes = "multipart/form-data")
    @Operation(summary = "Crear análisis desde PDF",
            description = "Acepta un PDF application/pdf con firma %PDF-, incluida una digitalización sin capa textual. Los defaults configurables son 10 MiB y 50 páginas. STANDARD requiere sesión activa, consentimiento vigente y CSRF; ADMIN requiere Bearer JWT. Idempotency-Key acepta un UUID v4 opcional durante la transición; el fingerprint usa los bytes exactos y no el filename. El PDF original se persiste de forma durable y se envía como adjunto multimodal; esta ruta requiere un proveedor con soporte PDF y no hace fallback a texto.",
            security = {
                    @SecurityRequirement(name = OpenApiConfig.STANDARD_SESSION),
                    @SecurityRequirement(name = OpenApiConfig.BEARER_AUTH)
            })
    @ApiResponses({
            @ApiResponse(responseCode = "202", description = "PDF inspeccionado, persistido y análisis recibido"),
            @ApiResponse(responseCode = "400", description = "INVALID_IDEMPOTENCY_KEY o clave requerida por configuración"),
            @ApiResponse(responseCode = "401", description = "Sesión STANDARD o Bearer ADMIN inválido"),
            @ApiResponse(responseCode = "403", description = "CSRF STANDARD inválido"),
            @ApiResponse(responseCode = "409", description = "Consentimiento pendiente, clave en progreso o conflicto de payload"),
            @ApiResponse(responseCode = "413", description = "PDF_TOO_LARGE"),
            @ApiResponse(responseCode = "415", description = "UNSUPPORTED_PDF_MEDIA_TYPE"),
            @ApiResponse(responseCode = "429", description = "Cuota o análisis activo STANDARD"),
            @ApiResponse(responseCode = "422", description = "PDF inválido, cifrado o fuera del límite de páginas"),
            @ApiResponse(responseCode = "503", description = "Preprocesamiento, IA o soporte multimodal no disponible")
    })
    public ResponseEntity<AnalysisCreatedResponse> createPdf(
            @RequestPart(name = "file", required = false) MultipartFile file,
            @RequestHeader(name = "Idempotency-Key", required = false) String idempotencyKey,
            HttpServletRequest request,
            Authentication authentication) {
        AnalysisCreatedResponse created = service.createPdf(
                accessResolver.resolve(request, authentication), file, idempotencyKey);
        return accepted(created);
    }

    @PostMapping(value = "/image", consumes = "multipart/form-data")
    @Operation(summary = "Crear análisis desde una imagen",
            description = "Acepta un JPEG o PNG y una descripción opcional. STANDARD requiere sesión, consentimiento y CSRF; ADMIN requiere Bearer JWT. La modalidad permanece deshabilitada hasta completar el procesamiento y la inferencia multimodal.",
            security = {
                    @SecurityRequirement(name = OpenApiConfig.STANDARD_SESSION),
                    @SecurityRequirement(name = OpenApiConfig.BEARER_AUTH)
            })
    @ApiResponses({
            @ApiResponse(responseCode = "202", description = "Imagen preparada, persistida y análisis recibido"),
            @ApiResponse(responseCode = "409", description = "Consentimiento o idempotencia en conflicto"),
            @ApiResponse(responseCode = "413", description = "IMAGE_TOO_LARGE"),
            @ApiResponse(responseCode = "415", description = "UNSUPPORTED_IMAGE_MEDIA_TYPE"),
            @ApiResponse(responseCode = "422", description = "Imagen o descripción inválida"),
            @ApiResponse(responseCode = "503", description = "IMAGE_ANALYSIS_UNAVAILABLE")
    })
    public ResponseEntity<AnalysisCreatedResponse> createImage(
            @RequestPart(name = "file", required = false) List<MultipartFile> files,
            @RequestParam(name = "description", required = false) String description,
            @RequestHeader(name = "Idempotency-Key", required = false) String idempotencyKey,
            HttpServletRequest request,
            Authentication authentication) {
        return accepted(service.createImage(accessResolver.resolve(request, authentication),
                files, description, idempotencyKey));
    }

    @PostMapping(value = "/audio", consumes = "multipart/form-data")
    @Operation(summary = "Crear análisis desde audio",
            description = "Acepta una descripción hablada en español (WebM, MP3, MP4/M4A/3GP, WAV, OGG o FLAC), con defaults configurables de 20 MiB y 180 segundos. video/mp4 y video/3gpp se admiten solo como aliases de transporte para contenedores de audio; Python exige audio decodificable y rechaza archivos con pista de video. STANDARD requiere sesión activa, consentimiento vigente y CSRF; ADMIN requiere Bearer JWT. Idempotency-Key acepta un UUID v4 opcional durante la transición; el fingerprint usa tipo normalizado y bytes exactos. La transcripción usa faster-whisper local, el audio no se persiste y el análisis reutiliza el pipeline asíncrono existente.",
            security = {
                    @SecurityRequirement(name = OpenApiConfig.STANDARD_SESSION),
                    @SecurityRequirement(name = OpenApiConfig.BEARER_AUTH)
            })
    @ApiResponses({
            @ApiResponse(responseCode = "202", description = "Audio transcrito y análisis recibido"),
            @ApiResponse(responseCode = "400", description = "INVALID_IDEMPOTENCY_KEY o clave requerida por configuración"),
            @ApiResponse(responseCode = "401", description = "Sesión STANDARD o Bearer ADMIN inválido"),
            @ApiResponse(responseCode = "403", description = "CSRF STANDARD inválido"),
            @ApiResponse(responseCode = "409", description = "Consentimiento pendiente, clave en progreso o conflicto de payload"),
            @ApiResponse(responseCode = "413", description = "AUDIO_TOO_LARGE"),
            @ApiResponse(responseCode = "415", description = "UNSUPPORTED_AUDIO_MEDIA_TYPE"),
            @ApiResponse(responseCode = "429", description = "Cuota o análisis activo STANDARD"),
            @ApiResponse(responseCode = "422", description = "Audio inválido, demasiado largo o transcripción fuera de límites"),
            @ApiResponse(responseCode = "503", description = "Transcripción local o IA no disponible")
    })
    public ResponseEntity<AnalysisCreatedResponse> createAudio(
            @RequestPart(name = "file", required = false) MultipartFile file,
            @RequestHeader(name = "Idempotency-Key", required = false) String idempotencyKey,
            HttpServletRequest request,
            Authentication authentication) {
        AnalysisCreatedResponse created = service.createAudio(
                accessResolver.resolve(request, authentication), file, idempotencyKey);
        return accepted(created);
    }

    @GetMapping("/{analysisId}")
    @Operation(summary = "Consultar análisis",
            description = "STANDARD se aísla por session_id; ADMIN por user_id y contexto ADMIN. No expone invocaciones ni metadata del proveedor.",
            security = {
                    @SecurityRequirement(name = OpenApiConfig.STANDARD_SESSION),
                    @SecurityRequirement(name = OpenApiConfig.BEARER_AUTH)
            })
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "Estado, resultado o fallo público"),
            @ApiResponse(responseCode = "401", description = "Sesión STANDARD o Bearer ADMIN inválido"),
            @ApiResponse(responseCode = "404", description = "No existe para el actor y contexto actuales")
    })
    public AnalysisResponse get(@PathVariable UUID analysisId, HttpServletRequest request,
            Authentication authentication) {
        return service.get(accessResolver.resolve(request, authentication), analysisId);
    }

    private ResponseEntity<AnalysisCreatedResponse> accepted(AnalysisCreatedResponse created) {
        long retryAfter = Math.max(1, properties.pollInterval().toSeconds());
        return ResponseEntity.accepted()
                .location(URI.create("/identipat-ia/analyses/" + created.analysisId()))
                .header(HttpHeaders.RETRY_AFTER, Long.toString(retryAfter))
                .body(created);
    }
}
