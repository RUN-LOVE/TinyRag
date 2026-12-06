package com.tinyrag.ingest;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.ai.embedding.Embedding;
import org.springframework.ai.embedding.EmbeddingModel;
import org.springframework.ai.retry.NonTransientAiException;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

import java.util.Arrays;
import java.util.List;

@Component
@ConditionalOnProperty(name = "tinyrag.embedding.provider", havingValue = "openai")
public class SpringAiEmbeddingService implements EmbeddingService {
    private final EmbeddingModel model;
    private final ObjectMapper json;
    private final String modelId;

    public SpringAiEmbeddingService(
            EmbeddingModel model,
            ObjectMapper json,
            @Value("${spring.ai.openai.embedding.options.model}") String modelName,
            @Value("${spring.ai.openai.embedding.api-key:${spring.ai.openai.api-key}}") String apiKey) {
        if (apiKey.isBlank() || apiKey.trim().equals("unused")) {
            throw new IllegalArgumentException("使用外部 Embedding 模型前请配置 TINYRAG_EMBEDDING_API_KEY");
        }
        if (modelName.isBlank()) {
            throw new IllegalArgumentException("请配置 TINYRAG_EMBEDDING_MODEL");
        }

        this.model = model;
        this.json = json;
        this.modelId = "openai:" + modelName;
    }

    @Override
    public String modelId() {
        return modelId;
    }

    @Override
    public List<float[]> embed(List<String> texts) {
        List<Embedding> results;
        try {
            results = model.embedForResponse(texts).getResults();
        } catch (NonTransientAiException exception) {
            if (isFreeQuotaExhausted(exception)) {
                throw new EmbeddingQuotaExceededException();
            }
            throw exception;
        }

        if (results.size() != texts.size()) {
            throw new InvalidEmbeddingException("模型返回的向量数量与分块数量不一致");
        }

        // 按响应里的 index 对应原文。兼容接口可能以不同顺序返回一批向量。
        float[][] ordered = new float[texts.size()][];
        for (Embedding result : results) {
            Integer index = result.getIndex();
            if (index == null || index < 0 || index >= texts.size() || ordered[index] != null) {
                throw new InvalidEmbeddingException("模型返回无效或重复的向量序号");
            }
            float[] values = result.getOutput();
            if (values == null) {
                throw new InvalidEmbeddingException("模型返回空向量");
            }
            ordered[index] = values;
        }
        return Arrays.asList(ordered);
    }

    private boolean isFreeQuotaExhausted(NonTransientAiException exception) {
        String message = exception.getMessage();
        if (message == null || !message.startsWith("HTTP ")) {
            return false;
        }

        // Spring AI 1.1 将 HTTP 状态和响应体合成异常消息。只识别明确的错误码。
        int bodyStart = message.indexOf(" - ");
        if (bodyStart < 0) {
            return false;
        }
        try {
            JsonNode body = json.readTree(message.substring(bodyStart + 3));
            if (body == null || !body.isObject()) {
                return false;
            }
            JsonNode error = body.path("error");
            return EmbeddingQuotaExceededException.FREE_TIER_ONLY.equals(error.path("code").asText())
                    || EmbeddingQuotaExceededException.FREE_TIER_ONLY.equals(body.path("code").asText());
        } catch (JsonProcessingException ignored) {
            return false;
        }
    }
}
