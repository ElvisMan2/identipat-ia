package com.mnk.identipatia.ai.exception;

import java.util.Objects;

public class GenerativeAiException extends RuntimeException {

    private final GenerativeAiErrorType type;
    private final String provider;
    private final boolean retryable;
    private final String finishReason;

    public GenerativeAiException(
            GenerativeAiErrorType type,
            String provider,
            boolean retryable,
            String sanitizedMessage,
            Throwable cause) {
        this(type, provider, retryable, sanitizedMessage, cause, null);
    }

    public GenerativeAiException(
            GenerativeAiErrorType type,
            String provider,
            boolean retryable,
            String sanitizedMessage,
            Throwable cause,
            String finishReason) {
        super(requireMessage(sanitizedMessage), cause);
        this.type = Objects.requireNonNull(type, "type must not be null");
        this.provider = requireProvider(provider);
        this.retryable = retryable;
        this.finishReason = finishReason;
    }

    public GenerativeAiErrorType type() {
        return type;
    }

    public String provider() {
        return provider;
    }

    public boolean retryable() {
        return retryable;
    }

    public String finishReason() {
        return finishReason;
    }

    private static String requireProvider(String provider) {
        if (provider == null || provider.isBlank()) {
            throw new IllegalArgumentException("provider must not be blank");
        }
        return provider;
    }

    private static String requireMessage(String message) {
        if (message == null || message.isBlank()) {
            throw new IllegalArgumentException("sanitizedMessage must not be blank");
        }
        return message;
    }
}
