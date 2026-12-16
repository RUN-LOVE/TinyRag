package com.tinyrag.ingest;

class EmbeddingQuotaExceededException extends RuntimeException {
    static final String FREE_TIER_ONLY = "AllocationQuota.FreeTierOnly";

    EmbeddingQuotaExceededException() {
        super("向量模型免费额度已用完，百炼已按「用完即停」设置暂停调用。充值不会自动关闭此设置。"
                + "请确认该向量模型的计费设置，或切换到可用模型后重试。");
    }
}
