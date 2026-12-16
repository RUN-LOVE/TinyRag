package com.tinyrag.db;

public record ChunkCandidate(
        String chunkId,
        String documentId,
        String documentName,
        int chunkIndex,
        String content,
        String location,
        double similarity) {
}
