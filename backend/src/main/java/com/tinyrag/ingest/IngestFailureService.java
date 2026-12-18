package com.tinyrag.ingest;

import com.tinyrag.db.DocumentMapper;
import com.tinyrag.db.IngestFailureMapper;
import com.tinyrag.db.IngestFailureMapper.Failure;
import com.tinyrag.db.OutboxMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.util.List;
import java.util.UUID;

@Service
public class IngestFailureService {
    private static final Logger log = LoggerFactory.getLogger(IngestFailureService.class);
    private final IngestFailureMapper failures;
    private final DocumentMapper documents;
    private final OutboxMapper outbox;

    public IngestFailureService(IngestFailureMapper failures, DocumentMapper documents, OutboxMapper outbox) {
        this.failures = failures;
        this.documents = documents;
        this.outbox = outbox;
    }

    public record Page(List<Failure> items, boolean hasNext) {}

    public Page page(boolean pending, int page) {
        if (page < 1) throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "页码无效");
        List<Failure> list = failures.page(pending, (page - 1L) * 20);
        return new Page(list.stream().limit(20).toList(), list.size() > 20);
    }

    // 由失败状态的条件更新赢家调用。失败详情与待投递死信必须跟随同一事务。
    void record(String documentId, String stage) {
        String id = UUID.randomUUID().toString();
        failures.recordFailure(id, documentId, stage);
        outbox.deadLetter(documentId, id);
        log.warn("已登记文档死信 documentId={} failureId={} stage={}", documentId, id, stage);
    }

    @Transactional
    public void replay(String failureId, String userId) {
        var target = failures.target(failureId);
        if (target == null) throw conflict();
        retry(target.documentId(), target.attempt(), userId);
    }

    // 拥有者和管理员共用同一个更新条件。即使新一轮再次失败，旧记录仍不能再发起重试。
    void retry(String documentId, long attempt, String userId) {
        if (documents.retry(documentId, attempt) != 1) throw conflict();
        failures.markReplayed(documentId, attempt, userId);
        outbox.enqueue(documentId, 0);
        log.info("失败文档已重新排队 documentId={} previousAttempt={} actorId={}", documentId, attempt, userId);
    }

    private ResponseStatusException conflict() {
        return new ResponseStatusException(HttpStatus.CONFLICT, "该失败任务已处理或不再有效，请刷新列表");
    }
}
