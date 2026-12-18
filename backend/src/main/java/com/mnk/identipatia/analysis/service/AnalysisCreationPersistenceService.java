package com.mnk.identipatia.analysis.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.mnk.identipatia.analysis.dto.AnalysisCreatedResponse;
import com.mnk.identipatia.analysis.model.Analysis;
import com.mnk.identipatia.analysis.model.AnalysisInput;
import com.mnk.identipatia.analysis.model.AnalysisInputType;
import com.mnk.identipatia.analysis.model.AnalysisImageDocument;
import com.mnk.identipatia.analysis.model.AnalysisPdfDocument;
import com.mnk.identipatia.analysis.model.AnalysisStatus;
import com.mnk.identipatia.analysis.repository.AnalysisInputRepository;
import com.mnk.identipatia.analysis.repository.AnalysisImageDocumentRepository;
import com.mnk.identipatia.analysis.repository.AnalysisPdfDocumentRepository;
import com.mnk.identipatia.analysis.repository.AnalysisRepository;
import com.mnk.identipatia.legal.model.UserTermsAcceptance;
import com.mnk.identipatia.audit.JpaAuditAdapter;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.UUID;

@Service
public class AnalysisCreationPersistenceService {
    private final AnalysisRepository analysisRepository;
    private final AnalysisInputRepository inputRepository;
    private final AnalysisPdfDocumentRepository pdfDocumentRepository;
    private final AnalysisImageDocumentRepository imageDocumentRepository;
    private final Clock clock;
    private final JpaAuditAdapter auditAdapter;

    public AnalysisCreationPersistenceService(
            AnalysisRepository analysisRepository,
            AnalysisInputRepository inputRepository,
            AnalysisPdfDocumentRepository pdfDocumentRepository,
            AnalysisImageDocumentRepository imageDocumentRepository,
            Clock clock, JpaAuditAdapter auditAdapter) {
        this.analysisRepository = analysisRepository;
        this.inputRepository = inputRepository;
        this.pdfDocumentRepository = pdfDocumentRepository;
        this.imageDocumentRepository = imageDocumentRepository;
        this.clock = clock;
        this.auditAdapter = auditAdapter;
    }

    @Transactional
    public AnalysisCreatedResponse create(
            AnalysisAccessContext access,
            AnalysisInputType inputType,
            String originalText,
            String processedText,
            JsonNode sourceMetadata,
            UserTermsAcceptance acceptance) {
        return create(access, inputType, originalText, processedText, sourceMetadata, acceptance, null);
    }

    @Transactional
    public AnalysisCreatedResponse create(
            AnalysisAccessContext access,
            AnalysisInputType inputType,
            String originalText,
            String processedText,
            JsonNode sourceMetadata,
            UserTermsAcceptance acceptance,
            PdfDocumentPayload pdfDocument) {
        return create(access, inputType, originalText, processedText, sourceMetadata, acceptance,
                pdfDocument, null);
    }

    @Transactional
    public AnalysisCreatedResponse create(
            AnalysisAccessContext access,
            AnalysisInputType inputType,
            String originalText,
            String processedText,
            JsonNode sourceMetadata,
            UserTermsAcceptance acceptance,
            PdfDocumentPayload pdfDocument,
            ImageDocumentPayload imageDocument) {
        if ((inputType == AnalysisInputType.PDF) != (pdfDocument != null)
                || (inputType == AnalysisInputType.IMAGE) != (imageDocument != null)) {
            throw new IllegalArgumentException("Binary document does not match analysis input type");
        }
        // PostgreSQL TIMESTAMPTZ is microsecond-precise. Returning the same
        // precision on the first 202 keeps a durable replay byte-for-byte stable.
        Instant now = clock.instant().truncatedTo(ChronoUnit.MICROS);
        UUID analysisId = UUID.randomUUID();

        Analysis analysis = new Analysis();
        analysis.setAnalysisId(analysisId);
        analysis.setUserId(access.user().getUserId());
        analysis.setSessionId(access.session() == null ? null : access.session().getSessionId());
        analysis.setTermsAcceptanceId(acceptance == null ? null : acceptance.getAcceptanceId());
        analysis.setInputType(inputType);
        analysis.setStatus(AnalysisStatus.RECEIVED);
        analysis.setCreatedAt(now);
        analysis.setUpdatedAt(now);
        auditAdapter.insert(analysis, access.requireAuditContext());
        analysisRepository.save(analysis);

        AnalysisInput input = new AnalysisInput();
        input.setAnalysisId(analysisId);
        input.setOriginalText(originalText);
        input.setProcessedText(processedText);
        input.setSourceMetadata(sourceMetadata);
        input.setCreatedAt(now);
        input.setProcessedAt(now);
        auditAdapter.insert(input, access.requireAuditContext());
        inputRepository.saveAndFlush(input);

        if (pdfDocument != null) {
            AnalysisPdfDocument document = new AnalysisPdfDocument();
            document.setAnalysisId(analysisId);
            document.setContent(pdfDocument.content());
            document.setMediaType(pdfDocument.mediaType());
            document.setSizeBytes(pdfDocument.content().length);
            document.setSha256(pdfDocument.sha256());
            document.setCreatedAt(now);
            auditAdapter.insert(document, access.requireAuditContext());
            pdfDocumentRepository.saveAndFlush(document);
        }
        if (imageDocument != null) {
            AnalysisImageDocument document = new AnalysisImageDocument();
            document.setAnalysisId(analysisId);
            document.setContent(imageDocument.content());
            document.setMediaType(imageDocument.mediaType());
            document.setSizeBytes(imageDocument.content().length);
            document.setSha256(imageDocument.sha256());
            document.setOriginalSha256(imageDocument.originalSha256());
            document.setOriginalSizeBytes(imageDocument.originalSizeBytes());
            document.setWidth(imageDocument.width());
            document.setHeight(imageDocument.height());
            document.setNormalizationVersion(imageDocument.normalizationVersion());
            document.setCreatedAt(now);
            auditAdapter.insert(document, access.requireAuditContext());
            imageDocumentRepository.saveAndFlush(document);
        }

        return new AnalysisCreatedResponse(analysisId, AnalysisStatus.RECEIVED,
                analysis.getCreatedAt().truncatedTo(ChronoUnit.MICROS));
    }

    public record PdfDocumentPayload(byte[] content, String mediaType, String sha256) {
        public PdfDocumentPayload {
            content = content.clone();
        }

        @Override
        public byte[] content() {
            return content.clone();
        }
    }

    public record ImageDocumentPayload(byte[] content, String mediaType, String sha256,
            String originalSha256, long originalSizeBytes, int width, int height,
            String normalizationVersion) {
        public ImageDocumentPayload {
            content = content.clone();
        }

        @Override
        public byte[] content() {
            return content.clone();
        }
    }
}
