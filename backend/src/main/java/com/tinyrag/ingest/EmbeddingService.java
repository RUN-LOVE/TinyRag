package com.tinyrag.ingest;

import java.util.List;

public interface EmbeddingService {
    String modelId();

    /** 返回与输入文本顺序一致的向量。 */
    List<float[]> embed(List<String> texts);
}
