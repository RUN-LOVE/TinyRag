package com.tinyrag.ingest;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.List;
import java.util.StringJoiner;

@Service
public class DocumentVectorizer {
    private static final int MAX_BATCH_SIZE = 64;
    private static final int MAX_VECTOR_DIMENSIONS = 16_000;

    private final EmbeddingService embeddings;
    private final int batchSize;
    private final int expectedDimensions;

    public DocumentVectorizer(
            EmbeddingService embeddings,
            @Value("${tinyrag.embedding.batch-size}") int batchSize,
            @Value("${tinyrag.embedding.expected-dimensions}") int expectedDimensions) {
        if (batchSize < 1 || batchSize > MAX_BATCH_SIZE) {
            throw new IllegalArgumentException("TINYRAG_EMBEDDING_BATCH_SIZE 必须在 1 到 64 之间");
        }
        if (expectedDimensions < 0 || expectedDimensions > MAX_VECTOR_DIMENSIONS) {
            throw new IllegalArgumentException("TINYRAG_EMBEDDING_DIMENSIONS 必须在 0 到 16000 之间");
        }
        this.embeddings = embeddings;
        this.batchSize = batchSize;
        this.expectedDimensions = expectedDimensions;
    }

    public VectorizedDocument vectorize(List<String> chunks) {
        if (chunks.isEmpty()) {
            throw new InvalidEmbeddingException("文档没有可向量化的分块");
        }

        // 先验证完整文档，避免某一批失败时留下部分向量。
        List<VectorizedChunk> vectorized = new ArrayList<>(chunks.size());
        int dimensions = expectedDimensions;
        for (int start = 0; start < chunks.size(); start += batchSize) {
            int end = Math.min(start + batchSize, chunks.size());
            List<String> batch = chunks.subList(start, end);
            List<float[]> vectors = embeddings.embed(batch);
            if (vectors.size() != batch.size()) {
                throw new InvalidEmbeddingException("模型返回的向量数量与分块数量不一致");
            }

            for (int index = 0; index < batch.size(); index++) {
                float[] values = vectors.get(index);
                if (values == null || values.length == 0 || values.length > MAX_VECTOR_DIMENSIONS) {
                    throw new InvalidEmbeddingException("模型返回空向量或超出 pgvector 支持的维度");
                }
                if (dimensions == 0) {
                    dimensions = values.length;
                }
                if (values.length != dimensions) {
                    throw new InvalidEmbeddingException(
                            "向量维度不一致，预期 " + dimensions + "，实际 " + values.length);
                }
                vectorized.add(new VectorizedChunk(batch.get(index), vectorLiteral(values)));
            }
        }
        return new VectorizedDocument(embeddings.modelId(), dimensions, List.copyOf(vectorized));
    }

    public String modelId() {
        return embeddings.modelId();
    }

    private static String vectorLiteral(float[] values) {
        StringJoiner literal = new StringJoiner(",", "[", "]");
        boolean nonZero = false;
        for (float value : values) {
            if (!Float.isFinite(value)) {
                throw new InvalidEmbeddingException("模型返回了非有限数值");
            }
            nonZero |= value != 0;
            literal.add(Float.toString(value));
        }
        if (!nonZero) {
            throw new InvalidEmbeddingException("模型返回了零向量，无法计算余弦相似度");
        }
        return literal.toString();
    }

    public record VectorizedDocument(String modelId, int dimensions, List<VectorizedChunk> chunks) {
    }

    public record VectorizedChunk(String content, String vector) {
    }
}
