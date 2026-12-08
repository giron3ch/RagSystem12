package com.ragsystem12.rag;

import java.util.List;

/** Cloud model boundary. Tests replace this adapter with a deterministic local server. */
public interface ModelClient {
    boolean chatConfigured();
    boolean embeddingConfigured();
    String embeddingModel();
    int embeddingDimensions();
    List<float[]> embed(List<String> texts, RequestCancellation cancellation);
    String complete(List<ModelMessage> messages, RequestCancellation cancellation);
}
