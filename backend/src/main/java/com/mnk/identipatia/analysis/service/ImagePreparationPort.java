package com.mnk.identipatia.analysis.service;

public interface ImagePreparationPort {
    boolean available();

    PreparedImage prepare(byte[] originalBytes, String canonicalMediaType);

    record PreparedImage(byte[] content, String mediaType, int width, int height,
            String normalizationVersion) {
        public PreparedImage {
            content = content == null ? null : content.clone();
        }

        @Override
        public byte[] content() {
            return content == null ? null : content.clone();
        }
    }
}
