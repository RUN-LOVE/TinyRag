package com.tinyrag.ingest;

import org.springframework.ai.embedding.EmbeddingModel;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

@Component
@ConditionalOnProperty(name = "tinyrag.embedding.provider", havingValue = "openai")
public class SpringAiEmbeddingService implements EmbeddingService {
    private final EmbeddingModel model;
    public SpringAiEmbeddingService(EmbeddingModel model) { this.model = model; }
    @Override public float[] embed(String text) { return model.embed(text); }
}
