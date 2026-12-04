package com.mnk.identipatia.preprocessing.client;

import com.mnk.identipatia.analysis.config.AnalysisProperties;
import com.mnk.identipatia.analysis.service.ImagePreparationPort;
import org.springframework.stereotype.Component;

@Component
public class HttpImagePreparationAdapter implements ImagePreparationPort {
    private final PreprocessingServiceClient client;
    private final AnalysisProperties properties;

    public HttpImagePreparationAdapter(PreprocessingServiceClient client, AnalysisProperties properties) {
        this.client = client;
        this.properties = properties;
    }

    @Override
    public boolean available() {
        return true;
    }

    @Override
    public PreparedImage prepare(byte[] originalBytes, String canonicalMediaType) {
        return client.normalizeImage(originalBytes, canonicalMediaType,
                properties.image().maxFileSizeBytes());
    }
}
