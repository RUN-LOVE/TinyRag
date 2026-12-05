package com.tinyrag.ingest;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

/** Deterministic smoke-test vectors. This mode does not provide semantic retrieval quality. */
@Component
@ConditionalOnProperty(name = "tinyrag.embedding.provider", havingValue = "local", matchIfMissing = true)
public class LocalEmbeddingService implements EmbeddingService {
    @Override
    public float[] embed(String text) {
        float[] vector = new float[64];
        String normalized = text.toLowerCase();
        normalized.codePoints().forEach(codePoint -> {
            int slot = Math.floorMod(codePoint * 31, vector.length);
            vector[slot] += 1;
        });
        double norm = 0;
        for (float value : vector) norm += value * value;
        if (norm == 0) throw new IllegalArgumentException("无法对空文本向量化");
        float scale = (float) Math.sqrt(norm);
        for (int i = 0; i < vector.length; i++) vector[i] /= scale;
        return vector;
    }
}
