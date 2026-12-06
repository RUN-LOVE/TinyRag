package com.tinyrag.ingest;

import com.tinyrag.db.DocumentMapper;
import com.tinyrag.db.DocumentRow;
import com.tinyrag.ingest.DocumentVectorizer.VectorizedDocument;
import org.apache.tika.Tika;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;

@Component
public class IngestConsumer {
    private static final Logger log = LoggerFactory.getLogger(IngestConsumer.class);
    private static final int CHUNK_SIZE = 800;
    private static final int CHUNK_OVERLAP = 100;

    private final DocumentMapper documents;
    private final ChunkPersistence persistence;
    private final DocumentVectorizer vectorizer;
    private final Path storageRoot;

    public IngestConsumer(
            DocumentMapper documents,
            ChunkPersistence persistence,
            DocumentVectorizer vectorizer,
            @Value("${tinyrag.storage-path}") String storagePath) {
        this.documents = documents;
        this.persistence = persistence;
        this.vectorizer = vectorizer;
        this.storageRoot = Path.of(storagePath).toAbsolutePath().normalize();
    }

    @KafkaListener(topics = "${tinyrag.topic}")
    public void ingest(String documentId) {
        // Outbox 可能重发。只有抢到 PENDING -> PROCESSING 的消费者才执行任务。
        if (documents.claim(documentId) != 1) {
            log.debug("文档不存在或无需重新处理 documentId={}", documentId);
            return;
        }

        DocumentRow document = documents.selectById(documentId);
        if (document == null) {
            log.debug("文档在领取任务后被删除 documentId={}", documentId);
            return;
        }

        long startedAt = System.nanoTime();
        log.info("开始处理文档 documentId={} workspaceId={} kind={}",
                documentId, document.workspaceId, document.kind);

        String stage = "解析";
        try {
            Path file = storageRoot.resolve(document.storagePath).normalize();
            if (!file.startsWith(storageRoot)) {
                throw new IllegalStateException("非法文件路径");
            }

            String text = new Tika().parseToString(file).replace('\u0000', ' ').trim();
            if (text.isBlank()) {
                String reason = document.kind.equals("PDF")
                        ? "没有提取到文本。扫描版 PDF 暂不支持"
                        : "没有提取到有效文本";
                documents.failed(documentId, reason);
                log.warn("文档无可提取文本 documentId={} workspaceId={} kind={} elapsedMs={}",
                        documentId, document.workspaceId, document.kind, elapsedMillis(startedAt));
                return;
            }

            List<String> chunks = split(text);
            log.debug("解析切片完成 documentId={} chunkCount={} elapsedMs={}",
                    documentId, chunks.size(), elapsedMillis(startedAt));

            stage = "向量化";
            long embeddingStartedAt = System.nanoTime();
            VectorizedDocument vectorized = vectorizer.vectorize(chunks);
            log.debug("向量化完成 documentId={} model={} dimensions={} chunkCount={} elapsedMs={}",
                    documentId, vectorized.modelId(), vectorized.dimensions(),
                    vectorized.chunks().size(), elapsedMillis(embeddingStartedAt));

            stage = "写入数据库";
            persistence.replace(document, vectorized);
            log.info("文档处理完成 documentId={} workspaceId={} model={} dimensions={} chunkCount={} elapsedMs={}",
                    documentId, document.workspaceId, vectorized.modelId(), vectorized.dimensions(),
                    vectorized.chunks().size(), elapsedMillis(startedAt));
        } catch (EmbeddingQuotaExceededException exception) {
            log.warn("文档向量化受模型额度限制 documentId={} workspaceId={} providerCode={} elapsedMs={}",
                    documentId, document.workspaceId, EmbeddingQuotaExceededException.FREE_TIER_ONLY,
                    elapsedMillis(startedAt));
            documents.failed(documentId, exception.getMessage());
        } catch (InvalidEmbeddingException exception) {
            log.warn("文档向量验证失败 documentId={} workspaceId={} reason={} elapsedMs={}",
                    documentId, document.workspaceId, exception.getMessage(), elapsedMillis(startedAt));
            documents.failed(documentId, exception.getMessage());
        } catch (Exception exception) {
            // 第三方异常可能包含请求正文或响应内容，只记录阶段和异常类型。
            log.error("文档处理失败 documentId={} workspaceId={} stage={} errorType={} elapsedMs={}",
                    documentId, document.workspaceId, stage, exception.getClass().getSimpleName(),
                    elapsedMillis(startedAt));
            documents.failed(documentId, "文档" + stage + "失败，请重试或联系管理员");
        }
    }

    static List<String> split(String source) {
        String text = source.replaceAll("[\\t\\r ]+", " ").replaceAll("\\n{3,}", "\n\n");
        List<String> chunks = new ArrayList<>();
        for (int start = 0; start < text.length();) {
            int end = Math.min(start + CHUNK_SIZE, text.length());
            String chunk = text.substring(start, end).trim();
            if (!chunk.isEmpty()) {
                chunks.add(chunk);
            }
            if (end == text.length()) {
                break;
            }
            // 保留相邻分块的交叠文本，减少切片边界丢失上下文。
            start = end - CHUNK_OVERLAP;
        }
        return chunks;
    }

    private static long elapsedMillis(long startedAt) {
        return TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - startedAt);
    }
}
