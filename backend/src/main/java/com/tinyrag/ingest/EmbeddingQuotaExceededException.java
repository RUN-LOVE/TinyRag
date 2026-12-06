package com.tinyrag.ingest;

class EmbeddingQuotaExceededException extends RuntimeException {
    static final String FREE_TIER_ONLY = "AllocationQuota.FreeTierOnly";

    EmbeddingQuotaExceededException() {
        super("向量模型免费额度已用完。请恢复可用额度或切换模型后，点击重试。");
    }
}
