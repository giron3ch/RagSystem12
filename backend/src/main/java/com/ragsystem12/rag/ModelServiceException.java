package com.ragsystem12.rag;

/** Contains a safe client-facing explanation, never a provider body or API key. */
public final class ModelServiceException extends RuntimeException {
    public ModelServiceException(String message) {
        super(message);
    }
}
