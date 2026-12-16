package com.tinyrag.ingest;

import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.databind.JsonNode;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.MediaType;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientResponseException;

import java.net.http.HttpClient;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;

/** 通过方舟多模态接口对纯文本做向量化，原始文件不发给模型。 */
@Component
@ConditionalOnProperty(name = "tinyrag.embedding.provider", havingValue = "ark")
class ArkEmbeddingService implements EmbeddingService {
    private static final Logger log = LoggerFactory.getLogger(ArkEmbeddingService.class);
    private static final String DOCUMENT_INSTRUCTION = "Instruction:Compress the text into one word.\nQuery:";
    private static final String QUERY_INSTRUCTION =
            "Target_modality: text.\nInstruction:根据这个问题，找到能回答它的知识库原文。\nQuery:";

    private final RestClient client;
    private final String model;
    private final String path;
    private final int dimensions;

    ArkEmbeddingService(
            RestClient.Builder builder,
            @Value("${spring.ai.openai.api-key}") String key,
            @Value("${spring.ai.openai.base-url}") String baseUrl,
            @Value("${spring.ai.openai.embedding.embeddings-path}") String path,
            @Value("${spring.ai.openai.embedding.options.model}") String model,
            @Value("${spring.ai.openai.embedding.options.dimensions}") int dimensions) {
        if (key.isBlank() || key.equals("unused") || model.isBlank()) {
            throw new IllegalArgumentException("请配置方舟向量模型和密钥");
        }
        if (!path.equals("/api/v3/embeddings/multimodal") || (dimensions != 1024 && dimensions != 2048)) {
            throw new IllegalArgumentException("方舟纯文本向量需使用多模态接口，维度为 1024 或 2048");
        }
        var http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build();
        var factory = new JdkClientHttpRequestFactory(http);
        factory.setReadTimeout(Duration.ofSeconds(25));
        this.client = builder.baseUrl(baseUrl).requestFactory(factory)
                .defaultHeaders(headers -> headers.setBearerAuth(key)).build();
        this.path = path;
        this.model = model;
        this.dimensions = dimensions;
    }

    @Override
    public String modelId() {
        return "ark:" + model;
    }

    @Override
    public List<float[]> embed(List<String> texts, Purpose purpose) {
        long start = System.nanoTime();
        String instructions = purpose == Purpose.QUERY ? QUERY_INSTRUCTION : DOCUMENT_INSTRUCTION;
        // input 中多段内容会被融合为一个向量。每块独立请求，按原顺序交给统一的维度与非零校验。
        List<float[]> vectors = new ArrayList<>(texts.size());
        for (String text : texts) {
            Request request = new Request(model, List.of(new Input("text", text)), instructions, dimensions, "float");
            vectors.add(embedOne(request));
        }
        log.debug("方舟文本向量化完成 model={} purpose={} count={} elapsedMs={}", model, purpose,
                texts.size(), TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start));
        return vectors;
    }

    private float[] embedOne(Request request) {
        JsonNode response;
        try {
            response = client.post().uri(path).contentType(MediaType.APPLICATION_JSON)
                    .body(request).retrieve().body(JsonNode.class);
        } catch (RestClientResponseException failure) {
            // 5xx 交由文档任务统一重试，权限及参数错误不能靠重复调用修复。
            if (failure.getStatusCode().is5xxServerError()) {
                throw failure;
            }
            log.warn("方舟向量服务拒绝请求 model={} httpStatus={}", model, failure.getStatusCode().value());
            throw new InvalidEmbeddingException(switch (failure.getStatusCode().value()) {
                case 401, 403 -> "方舟向量请求未获授权，请检查密钥和模型权限。";
                case 404 -> "方舟向量模型未开通或接入点不可用，请在开通管理中核对模型和接入点。";
                case 429 -> "方舟向量服务限流或额度不足，请检查用量后重试。";
                default -> "方舟向量请求失败，请检查模型、输入长度和维度设置。";
            });
        }
        JsonNode values = response == null ? null : response.path("data").path("embedding");
        if (values == null || !values.isArray() || values.size() != dimensions) {
            throw new InvalidEmbeddingException("方舟返回的稠密向量缺失或维度不符");
        }
        float[] vector = new float[dimensions];
        for (int i = 0; i < dimensions; i++) {
            JsonNode element = values.get(i);
            if (!element.isNumber()) {
                throw new InvalidEmbeddingException("方舟返回的向量包含非数值元素");
            }
            vector[i] = element.floatValue();
        }
        return vector;
    }

    private record Input(String type, String text) {}
    private record Request(String model, List<Input> input, String instructions, int dimensions,
                           @JsonProperty("encoding_format") String encodingFormat) {}
}
