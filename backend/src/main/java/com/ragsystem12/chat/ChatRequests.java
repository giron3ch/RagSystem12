package com.ragsystem12.chat;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;

import java.util.List;

public final class ChatRequests {
    private ChatRequests() { }

    public record Conversation(@Size(max = 120) String title) { }

    public record Rename(@NotBlank @Size(max = 120) String title) { }

    public record Ask(@NotBlank @Size(max = 4000) String content,
                      @NotEmpty @Size(max = 20) List<@NotNull @Positive Long> knowledgeBaseIds,
                      @Size(max = 64) String requestId) { }

    public record Cancel(@NotBlank @Size(max = 64) String requestId) { }
}
