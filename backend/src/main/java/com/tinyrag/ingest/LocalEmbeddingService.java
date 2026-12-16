package com.tinyrag.ingest;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Locale;

/** 生成可重复的测试向量，用于验证文档处理和入库。 */
@Component
@ConditionalOnProperty(name = "tinyrag.embedding.provider", havingValue = "local", matchIfMissing = true)
public class LocalEmbeddingService implements EmbeddingService {
    private static final int DIMENSIONS = 64;

    @Override
    public String modelId() {
        return "local:char-hash-v1";
    }

    @Override
    public List<float[]> embed(List<String> texts, Purpose purpose) {
        return texts.stream().map(this::embedText).toList();
    }

    private float[] embedText(String text) {
        float[] vector = new float[DIMENSIONS];
        String normalized = text.toLowerCase(Locale.ROOT);
        normalized.codePoints().forEach(codePoint -> {
            int slot = Math.floorMod(codePoint * 31, vector.length);
            vector[slot] += 1;
        });

        // 使用单位向量，方便验证同一段文本产生的向量是否一致。
        double norm = 0;
        for (float value : vector) {
            norm += value * value;
        }
        if (norm == 0) {
            throw new InvalidEmbeddingException("无法对空文本向量化");
        }

        float scale = (float) Math.sqrt(norm);
        for (int i = 0; i < vector.length; i++) {
            vector[i] /= scale;
        }
        return vector;
    }
}
