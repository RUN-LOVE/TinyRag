package com.tinyrag.ingest;

import com.tinyrag.db.ChunkMapper;
import com.tinyrag.db.DocumentMapper;
import com.tinyrag.db.DocumentRow;
import com.tinyrag.db.OutboxMapper;
import org.junit.jupiter.api.Test;
import org.springframework.ai.retry.NonTransientAiException;
import org.springframework.ai.retry.TransientAiException;
import org.springframework.web.client.ResourceAccessException;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

class IngestRecoveryTest {
    private final DocumentMapper documents = mock(DocumentMapper.class);
    private final OutboxMapper outbox = mock(OutboxMapper.class);
    private final IngestFailureService failures = mock(IngestFailureService.class);
    private final IngestRecovery recovery = new IngestRecovery(documents, outbox, failures, 60);

    @Test
    void retryOnlyForTransientErrors() {
        assertTrue(IngestConsumer.isRetryable(new TransientAiException("503")));
        assertTrue(IngestConsumer.isRetryable(new ResourceAccessException("timeout")));
        assertFalse(IngestConsumer.isRetryable(new NonTransientAiException("401")));
        assertFalse(IngestConsumer.isRetryable(new EmbeddingQuotaExceededException()));
        assertFalse(IngestConsumer.isRetryable(new InvalidEmbeddingException("invalid vector")));
    }

    @Test
    void transientFailureAndTimeoutShareTwoRetries() {
        when(documents.requeue("doc", 1)).thenReturn(1);
        when(documents.requeue("doc", 2)).thenReturn(1);
        when(documents.expired(60)).thenReturn(List.of(attempt(2, 1)));
        when(documents.failed("doc", 3, "已自动重试 2 次。服务不可用")).thenReturn(1);
        recovery.failed(attempt(1, 0), "向量化", "服务不可用", true);
        recovery.recoverExpired();
        recovery.failed(attempt(3, 2), "向量化", "服务不可用", true);
        verify(failures).record("doc", "向量化");

        verify(outbox).enqueue("doc", 2);
        verify(outbox).enqueue("doc", 4);
        verifyNoMoreInteractions(outbox);
        verify(documents).failed("doc", 3, "已自动重试 2 次。服务不可用");
    }

    @Test
    void staleAttemptCannotQueueOrReplaceChunks() {
        // 领取序号已变化，两个条件更新均返回 0。
        DocumentRow expired = attempt(7, 0);
        recovery.failed(expired, "向量化", "服务不可用", true);
        recovery.failed(expired, "解析", "无效文档", false);
        verifyNoInteractions(failures);
        verify(documents).requeue("doc", 7);
        verifyNoInteractions(outbox);

        ChunkMapper chunks = mock(ChunkMapper.class);
        ChunkPersistence persistence = new ChunkPersistence(chunks, documents);
        var chunk = new DocumentVectorizer.VectorizedChunk("example", null, "[1]");
        var result = new DocumentVectorizer.VectorizedDocument("test", 1, List.of(chunk));
        assertFalse(persistence.replace(expired, result));
        verify(documents).ready("doc", 7, 1);
        verifyNoInteractions(chunks);
    }

    @Test
    void permanentFailureDoesNotQueueAgain() {
        when(documents.failed("doc", 1, "没有提取到有效文本")).thenReturn(1);
        recovery.failed(attempt(1, 0), "解析", "没有提取到有效文本", false);
        verify(failures).record("doc", "解析");
        verify(documents).failed("doc", 1, "没有提取到有效文本");
        verifyNoInteractions(outbox);
    }

    private static DocumentRow attempt(long number, int retries) {
        DocumentRow document = new DocumentRow();
        document.id = "doc";
        document.processingAttempt = number;
        document.retryCount = retries;
        return document;
    }
}
