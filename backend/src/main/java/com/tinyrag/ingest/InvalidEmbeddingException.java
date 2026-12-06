package com.tinyrag.ingest;

/** 消息来自本地校验，可以安全地写入状态和日志。 */
class InvalidEmbeddingException extends RuntimeException {
    InvalidEmbeddingException(String message) {
        super(message);
    }
}
