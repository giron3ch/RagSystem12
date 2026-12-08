package com.ragsystem12.rag;

/** A version-specific, authorized passage used as evidence for one answer. */
public record SearchHit(long chunkId, long documentId, long versionId, long knowledgeBaseId,
                        int versionNo, String title, String positionLabel, String content,
                        double score) {
}
