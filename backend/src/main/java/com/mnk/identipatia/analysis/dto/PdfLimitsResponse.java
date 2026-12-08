package com.mnk.identipatia.analysis.dto;

public record PdfLimitsResponse(
        long maxFileSizeBytes,
        int maxPages,
        int standardMaxPerHour,
        int standardMaxPer24Hours,
        int standardAudioMaxPer24Hours,
        int standardMaxActive,
        int globalMaxActive,
        int audioMaxPreprocessing) {
}
