package com.tinyrag.ingest;

public interface EmbeddingService {
    float[] embed(String text);
}
