package com.tinyrag.ingest;

import com.tinyrag.db.DocumentMapper;
import com.tinyrag.db.DocumentRow;
import com.tinyrag.db.OutboxMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class IngestRecovery {
    private static final Logger log = LoggerFactory.getLogger(IngestRecovery.class);
    private static final int MAX_RETRIES = 2;

    private final DocumentMapper documents;
    private final OutboxMapper outbox;
    private final IngestFailureService failures;
    private final int timeoutSeconds;

    public IngestRecovery(DocumentMapper documents, OutboxMapper outbox, IngestFailureService failures,
                          @Value("${tinyrag.ingest.timeout-seconds}") int timeoutSeconds) {
        if (timeoutSeconds < 1) {
            throw new IllegalArgumentException("TINYRAG_INGEST_TIMEOUT_SECONDS 必须大于零");
        }
        this.documents = documents;
        this.outbox = outbox;
        this.failures = failures;
        this.timeoutSeconds = timeoutSeconds;
    }

    @Transactional
    public void failed(DocumentRow document, String stage, String reason, boolean retryable) {
        if (retryable && document.retryCount < MAX_RETRIES) {
            requeue(document);
            return;
        }
        String message = retryable ? "已自动重试 2 次。" + reason : reason;
        if (documents.failed(document.id, document.processingAttempt, message) == 1) {
            failures.record(document.id, stage);
            log.warn("文档任务已失败 documentId={} attempt={} retries={}",
                    document.id, document.processingAttempt, document.retryCount);
        } else {
            log.debug("忽略过期任务失败结果 documentId={} attempt={}", document.id, document.processingAttempt);
        }
    }

    @Scheduled(fixedDelayString = "${tinyrag.ingest.scan-ms}")
    @Transactional
    public void recoverExpired() {
        // 扫描时只锁定本批过期任务；与正常失败共用重试次数，避免重启后无限重试。
        for (DocumentRow document : documents.expired(timeoutSeconds)) {
            log.warn("文档处理超时 documentId={} attempt={} timeoutSeconds={}",
                    document.id, document.processingAttempt, timeoutSeconds);
            failed(document, "处理超时", "文档处理超时，请重试或联系管理员", true);
        }
    }

    private void requeue(DocumentRow document) {
        if (documents.requeue(document.id, document.processingAttempt) != 1) {
            log.debug("忽略过期任务重试请求 documentId={} attempt={}", document.id, document.processingAttempt);
            return;
        }
        // 与状态更新一起提交，延迟由 Outbox 负责，不阻塞 Kafka 消费线程。
        int retry = document.retryCount + 1;
        int delaySeconds = retry * 2;
        outbox.enqueue(document.id, delaySeconds);
        log.info("安排文档自动重试 documentId={} attempt={} retry={} delaySeconds={}",
                document.id, document.processingAttempt, retry, delaySeconds);
    }
}
