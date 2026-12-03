package com.mnk.identipatia.analysis.service;

import com.mnk.identipatia.exception.ApiException;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;

@Component
public class UnavailableImagePreparationAdapter implements ImagePreparationPort {
    @Override
    public boolean available() {
        return false;
    }

    @Override
    public PreparedImage prepare(byte[] originalBytes, String canonicalMediaType) {
        throw new ApiException(HttpStatus.SERVICE_UNAVAILABLE, "IMAGE_ANALYSIS_UNAVAILABLE",
                "Image analysis is temporarily unavailable");
    }
}
