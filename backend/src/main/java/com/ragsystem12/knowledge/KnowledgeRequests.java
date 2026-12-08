package com.ragsystem12.knowledge;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.util.List;

/** Write contracts shared by knowledge management endpoints. */
public final class KnowledgeRequests {
    private KnowledgeRequests() { }

    public record KnowledgeBase(@NotBlank @Size(max = 100) String name,
                                @Size(max = 1000) String description, @NotNull Boolean enabled) { }

    public record Category(@NotBlank @Size(max = 80) String name, Long parentId,
                           @Size(max = 1000) String description) { }

    public record Tag(@NotBlank @Size(max = 40) String name) { }

    public record TextDocument(@NotBlank @Size(max = 200) String title,
                               @NotBlank @Size(max = 2_000_000) String content,
                               Long categoryId, @Size(max = 20) List<@NotBlank @Size(max = 40) String> tags) { }

    public record DocumentMetadata(@NotBlank @Size(max = 200) String title,
                                   @Size(max = 1000) String description, Long categoryId,
                                   @Size(max = 20) List<@NotBlank @Size(max = 40) String> tags) { }

    public record Revision(@NotBlank @Size(max = 2_000_000) String content,
                           @NotBlank @Size(max = 1000) String changeNote) { }

    public record BatchMetadata(@NotEmpty @Size(max = 100) List<@NotNull Long> documentIds,
                                Long categoryId, @Size(max = 20) List<@NotBlank @Size(max = 40) String> tags) { }
}
