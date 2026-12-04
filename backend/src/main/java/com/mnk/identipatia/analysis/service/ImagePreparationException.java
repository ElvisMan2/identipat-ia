package com.mnk.identipatia.analysis.service;

public class ImagePreparationException extends RuntimeException {
    public enum Reason {
        INVALID_IMAGE,
        IMAGE_TOO_LARGE,
        IMAGE_DIMENSION_LIMIT_EXCEEDED,
        UNSUPPORTED_IMAGE_MEDIA_TYPE,
        UNAVAILABLE
    }

    private final Reason reason;

    public ImagePreparationException(Reason reason) {
        super(reason.name());
        this.reason = reason;
    }

    public Reason reason() {
        return reason;
    }
}
