package com.tinyrag.ingest;

import com.tinyrag.db.DocumentMapper;
import com.tinyrag.db.DocumentRow;
import com.tinyrag.ingest.DocumentParser.SourceChunk;
import com.tinyrag.ingest.DocumentVectorizer.VectorizedDocument;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.ai.retry.TransientAiException;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.TransientDataAccessException;
import org.springframework.jdbc.CannotGetJdbcConnectionException;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;
import org.springframework.transaction.CannotCreateTransactionException;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClientResponseException;

import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.TimeUnit;

@Component
public class IngestConsumer {
    private static final Logger log = LoggerFactory.getLogger(IngestConsumer.class);

    private final DocumentMapper documents;
    private final IngestRecovery recovery;
    private final ChunkPersistence persistence;
    private final DocumentVectorizer vectorizer;
    private final Path storageRoot;
    private final UploadObjects objects;

    public IngestConsumer(
            DocumentMapper documents,
            IngestRecovery recovery,
            ChunkPersistence persistence,
            DocumentVectorizer vectorizer,
            UploadObjects objects,
            @Value("${tinyrag.storage-path}") String storagePath) {
        this.documents = documents;
        this.recovery = recovery;
        this.persistence = persistence;
        this.vectorizer = vectorizer;
        this.objects = objects;
        this.storageRoot = Path.of(storagePath).toAbsolutePath().normalize();
    }

    @KafkaListener(topics = "${tinyrag.topic}")
    public void ingest(ConsumerRecord<String, String> record) {
        String documentId = record.value();
        var header = record.headers().lastHeader(OutboxPublisher.EXPECTED_ATTEMPT);
        // 旧版任务没有序号。新版重投消息只有与当前处理轮次匹配时才能被领取。
        Long expected = null;
        if (header != null && header.value() != null) {
            try {
                expected = Long.valueOf(new String(header.value(), StandardCharsets.US_ASCII));
            } catch (NumberFormatException e) {
                log.warn("忽略无效任务序号 partition={} offset={}", record.partition(), record.offset());
                return;
            }
        }
        // Outbox 可能重发。只有抢到 PENDING -> PROCESSING 的消费者才执行任务。
        DocumentRow document = documents.claim(documentId, record.topic(), record.partition(), record.offset(), expected);
        if (document == null) {
            log.debug("文档不存在或无需重新处理 documentId={}", documentId);
            return;
        }

        long startedAt = System.nanoTime();
        log.info("开始处理文档 documentId={} workspaceId={} kind={} attempt={}",
                documentId, document.workspaceId, document.kind, document.processingAttempt);

        String stage = "解析";
        try {
            List<SourceChunk> chunks = parse(document);
            if (chunks.isEmpty()) {
                String reason = document.kind.equals("PDF")
                        ? "没有提取到文本。扫描版 PDF 暂不支持"
                        : "没有提取到有效文本";
                recovery.failed(document, stage, reason, false);
                log.warn("文档无可提取文本 documentId={} workspaceId={} kind={} elapsedMs={}",
                        documentId, document.workspaceId, document.kind, elapsedMillis(startedAt));
                return;
            }

            log.debug("解析切片完成 documentId={} chunkCount={} elapsedMs={}",
                    documentId, chunks.size(), elapsedMillis(startedAt));

            stage = "向量化";
            long embeddingStartedAt = System.nanoTime();
            VectorizedDocument vectorized = vectorizer.vectorizeChunks(chunks);
            log.debug("向量化完成 documentId={} model={} dimensions={} chunkCount={} elapsedMs={}",
                    documentId, vectorized.modelId(), vectorized.dimensions(),
                    vectorized.chunks().size(), elapsedMillis(embeddingStartedAt));

            stage = "写入数据库";
            if (!persistence.replace(document, vectorized)) {
                log.warn("忽略过期文档处理结果 documentId={} attempt={} elapsedMs={}",
                        documentId, document.processingAttempt, elapsedMillis(startedAt));
                return;
            }
            log.info("文档处理完成 documentId={} workspaceId={} model={} dimensions={} chunkCount={} elapsedMs={}",
                    documentId, document.workspaceId, vectorized.modelId(), vectorized.dimensions(),
                    vectorized.chunks().size(), elapsedMillis(startedAt));
        } catch (EmbeddingQuotaExceededException exception) {
            log.warn("文档向量化受模型额度限制 documentId={} workspaceId={} providerCode={} elapsedMs={}",
                    documentId, document.workspaceId, EmbeddingQuotaExceededException.FREE_TIER_ONLY,
                    elapsedMillis(startedAt));
            recovery.failed(document, stage, exception.getMessage(), false);
        } catch (InvalidEmbeddingException exception) {
            log.warn("文档向量验证失败 documentId={} workspaceId={} reason={} elapsedMs={}",
                    documentId, document.workspaceId, exception.getMessage(), elapsedMillis(startedAt));
            recovery.failed(document, stage, exception.getMessage(), false);
        } catch (Exception exception) {
            // 第三方异常可能包含请求正文或响应内容，只记录阶段和异常类型。
            log.error("文档处理失败 documentId={} workspaceId={} stage={} errorType={} elapsedMs={}",
                    documentId, document.workspaceId, stage, exception.getClass().getSimpleName(),
                    elapsedMillis(startedAt));
            recovery.failed(document, stage, "文档" + stage + "失败，请重试或联系管理员", isRetryable(exception));
        }
    }

    private List<SourceChunk> parse(DocumentRow document) throws Exception {
        if (!document.storagePath.startsWith(UploadObjects.PREFIX)) {
            Path file = storageRoot.resolve(document.storagePath).normalize();
            if (!file.startsWith(storageRoot)) throw new IllegalStateException("非法文件路径");
            return DocumentParser.parse(file, document.kind);
        }
        // PDFBox 需要可随机访问的文件。每次消费使用单独的临时路径，避免超时任务互相覆盖。
        Path temp = Files.createTempFile("tinyrag-", "." + document.kind.toLowerCase(java.util.Locale.ROOT));
        try {
            try (InputStream source = objects.open(document.storagePath.substring(UploadObjects.PREFIX.length()))) {
                Files.copy(source, temp, StandardCopyOption.REPLACE_EXISTING);
            } catch (IOException e) {
                throw new ResourceAccessException("读取对象存储失败", e);
            }
            return DocumentParser.parse(temp, document.kind);
        } finally {
            Files.deleteIfExists(temp);
        }
    }

    // 仅重试明确的临时故障，避免对错误凭证、无效文件、额度不足等重复请求模型。
    static boolean isRetryable(Exception exception) {
        if (exception instanceof RestClientResponseException response) {
            return response.getStatusCode().is5xxServerError();
        }
        return exception instanceof TransientAiException
                || exception instanceof ResourceAccessException
                || exception instanceof TransientDataAccessException
                || exception instanceof CannotGetJdbcConnectionException
                || exception instanceof CannotCreateTransactionException;
    }

    private static long elapsedMillis(long startedAt) {
        return TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - startedAt);
    }
}
