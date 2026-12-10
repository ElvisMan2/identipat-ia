package com.mnk.identipatia.ai.provider.gemini;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;

import java.util.Set;

@FunctionalInterface
interface GeminiResponseDiagnostics {

    Logger LOG = LoggerFactory.getLogger(GeminiResponseDiagnostics.class);
    Set<String> SAFE_REASONS = Set.of("NONE", "OTHER", "FINISH_REASON_UNSPECIFIED",
            "STOP", "MAX_TOKENS", "SAFETY", "PROHIBITED_CONTENT", "BLOCKLIST",
            "SPII", "RECITATION", "MODEL_ARMOR", "BLOCKED_REASON_UNSPECIFIED",
            "IMAGE_SAFETY", "IMAGE_PROHIBITED_CONTENT", "IMAGE_RECITATION", "JAILBREAK");

    void record(GeminiSafeResponseMetadata metadata);

    static GeminiResponseDiagnostics disabled() {
        return metadata -> {
        };
    }

    static String safeReason(String reason) {
        return SAFE_REASONS.contains(reason) ? reason : "OTHER";
    }

    static GeminiResponseDiagnostics logging() {
        return metadata -> {
            String analysisId = MDC.get("analysisId");
            String attemptNumber = MDC.get("attemptNumber");
            if (analysisId != null && attemptNumber != null) {
                LOG.info("gemini_response analysisId={} attemptNumber={} blockReason={} finishReasons={} "
                                + "candidateCount={} partCounts={} promptBlocked={} candidateBlocked={} "
                                + "promptTokens={} candidateTokens={} thoughtTokens={} totalTokens={}",
                        analysisId, attemptNumber, metadata.blockReason(), metadata.finishReasons(),
                        metadata.candidateCount(), metadata.partCounts(), metadata.promptBlocked(),
                        metadata.candidateBlocked(), metadata.promptTokenCount(),
                        metadata.candidatesTokenCount(), metadata.thoughtsTokenCount(),
                        metadata.totalTokenCount());
            }
        };
    }
}
