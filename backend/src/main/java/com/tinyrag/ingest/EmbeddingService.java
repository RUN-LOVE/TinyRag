package com.tinyrag.ingest;

import java.util.List;

public interface EmbeddingService {
    enum Purpose { DOCUMENT, QUERY }

    String modelId();

    /** 明确区分文档和问题，避免把单分块文档误当成查询。返回顺序与输入保持一致。 */
    List<float[]> embed(List<String> texts, Purpose purpose);
}
