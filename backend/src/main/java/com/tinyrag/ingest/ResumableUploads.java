package com.tinyrag.ingest;

import com.tinyrag.db.DocumentMapper;
import com.tinyrag.db.DocumentRow;
import com.tinyrag.db.UploadMapper;
import com.tinyrag.db.UploadSession;
import com.tinyrag.ingest.DocumentService.DocumentDto;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.server.ResponseStatusException;

import java.io.ByteArrayOutputStream;
import java.io.FileNotFoundException;
import java.io.IOException;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

@Service
public class ResumableUploads {
    private static final Logger log = LoggerFactory.getLogger(ResumableUploads.class);
    static final int PART_BYTES = 512 * 1024;
    private final DocumentService documents;
    private final DocumentMapper rows;
    private final UploadMapper sessions;
    private final UploadBitmap bitmap;
    private final UploadObjects objects;

    public ResumableUploads(DocumentService documents, DocumentMapper rows, UploadMapper sessions,
                            UploadBitmap bitmap, UploadObjects objects) {
        this.documents = documents;
        this.rows = rows;
        this.sessions = sessions;
        this.bitmap = bitmap;
        this.objects = objects;
    }

    public record Progress(String uploadId, int partSize, int partCount, List<Integer> uploaded,
                           OffsetDateTime expiresAt, DocumentDto document) {}

    @Transactional(rollbackFor = IOException.class)
    public Progress start(String workspaceId, String userId, String name, long size, String sha256) throws IOException {
        documents.requireOwner(workspaceId, userId);
        DocumentService.documentKind(name);
        if (size < 1 || size > DocumentService.MAX_UPLOAD_BYTES || !sha256.matches("[a-f0-9]{64}")) {
            throw invalid("文件大小或摘要无效");
        }
        // 同一文件不同标签页同时初始化时，只分配一个会话。不能跨工作区探测文件。
        rows.lockUpload("session:" + workspaceId + ":" + userId + ":" + sha256);
        DocumentRow existing = rows.byHash(workspaceId, sha256);
        if (existing != null) {
            return new Progress(null, PART_BYTES, 0, List.of(), null, DocumentDto.from(existing));
        }
        UploadSession session = sessions.byHash(workspaceId, userId, sha256);
        if (session != null && (session.expiresAt().isBefore(OffsetDateTime.now()) || session.documentId() != null)) {
            cleanup(session);
            session = null;
        }
        if (session == null) {
            String id = UUID.randomUUID().toString();
            sessions.create(new UploadSession(id, workspaceId, userId, sha256, name, size, null, null));
            session = sessions.forPart(id, workspaceId, userId);
        }
        if (session.sizeBytes() != size || !DocumentService.documentKind(session.name()).equals(DocumentService.documentKind(name))) {
            throw invalid("文件大小或类型与原上传任务不一致");
        }
        Progress progress = progress(session);
        log.info("分片会话就绪 workspaceId={} uploadId={} uploaded={} total={}",
                workspaceId, session.id(), progress.uploaded().size(), progress.partCount());
        return progress;
    }

    @Transactional
    public Progress status(String workspaceId, String userId, String id) {
        documents.requireOwner(workspaceId, userId);
        return progress(required(sessions.forPart(id, workspaceId, userId)));
    }

    private Progress progress(UploadSession session) {
        int count = count(session.sizeBytes());
        if (session.documentId() != null) {
            return new Progress(session.id(), PART_BYTES, count, List.of(), session.expiresAt(), completed(session));
        }
        return new Progress(session.id(), PART_BYTES, count, bitmap.uploaded(session, count), session.expiresAt(), null);
    }

    @Transactional(rollbackFor = IOException.class)
    public void part(String workspaceId, String userId, String id, int index, String digest, MultipartFile file) throws IOException {
        documents.requireOwner(workspaceId, userId);
        rows.lockUpload("part:" + id + ":" + index);
        UploadSession session = required(sessions.forPart(id, workspaceId, userId));
        if (session.documentId() != null) throw conflict("文件已合并");
        if (file.getSize() != partSize(session.sizeBytes(), index)) throw invalid("分片大小不正确");
        byte[] bytes = file.getBytes();
        if (!DocumentService.sha256(bytes).equals(digest)) throw invalid("分片校验失败");
        if (bitmap.uploaded(session, count(session.sizeBytes())).contains(index)) return;
        // 写入成功后才能置位。若写 Redis 前中断，重传同一键安全覆盖原分片。
        objects.put(partKey(session, index), bytes);
        bitmap.mark(session, index);
        log.debug("分片已保存 uploadId={} index={} bytes={}", id, index, bytes.length);
    }

    @Transactional(rollbackFor = IOException.class)
    public DocumentDto complete(String workspaceId, String userId, String id) throws IOException {
        long started = System.nanoTime();
        documents.requireOwner(workspaceId, userId);
        UploadSession session = required(sessions.forMerge(id, workspaceId, userId));
        if (session.documentId() != null) return completed(session);
        int total = count(session.sizeBytes());
        if (bitmap.uploaded(session, total).size() != total) throw conflict("分片尚未传完，请继续上传");
        byte[] bytes = assemble(session, total);
        if (!DocumentService.sha256(bytes).equals(session.sha256())) {
            bitmap.clear(session);
            throw conflict("整文件校验不通过，请重新选择原文件上传");
        }
        DocumentDto document = documents.register(workspaceId, userId, session.name(), bytes, true);
        sessions.complete(id, document.id());
        log.info("分片合并完成 uploadId={} documentId={} parts={} elapsedMs={}",
                id, document.id(), total, TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - started));
        return document;
    }

    // 最大 10 MiB，按序拼接后复用直传的内容校验。丢失的对象只清除对应位。
    private byte[] assemble(UploadSession session, int total) throws IOException {
        var content = new ByteArrayOutputStream((int) session.sizeBytes());
        for (int i = 0; i < total; i++) {
            int expected = partSize(session.sizeBytes(), i);
            try (var stream = objects.open(partKey(session, i))) {
                byte[] bytes = stream.readNBytes(expected + 1);
                if (bytes.length != expected) throw new FileNotFoundException();
                content.write(bytes);
            } catch (FileNotFoundException e) {
                bitmap.missing(session, i);
                throw conflict("存在缺失分片，请继续上传");
            }
        }
        return content.toByteArray();
    }

    private DocumentDto completed(UploadSession session) {
        DocumentRow row = rows.byHash(session.workspaceId(), session.sha256());
        if (row == null || !row.id.equals(session.documentId())) throw conflict("文档已删除，请重新上传");
        return DocumentDto.from(row);
    }

    @Scheduled(fixedDelay = 60000, initialDelay = 30000)
    @Transactional
    public void expire() {
        for (UploadSession session : sessions.expired()) {
            try {
                cleanup(session);
            } catch (IOException | RuntimeException error) {
                log.warn("分片清理失败，稍后重试 uploadId={} errorType={}", session.id(), error.getClass().getSimpleName());
            }
        }
    }

    private void cleanup(UploadSession session) throws IOException {
        for (int i = 0; i < count(session.sizeBytes()); i++) objects.remove(partKey(session, i));
        bitmap.clear(session);
        sessions.delete(session.id());
        log.info("过期分片已清理 uploadId={}", session.id());
    }

    static int count(long size) {
        return (int) ((size + PART_BYTES - 1) / PART_BYTES);
    }

    static int partSize(long size, int index) {
        if (index < 0 || index >= count(size)) throw invalid("分片编号无效");
        return (int) Math.min(PART_BYTES, size - (long) index * PART_BYTES);
    }

    private String partKey(UploadSession session, int index) {
        return "parts/" + session.workspaceId() + "/" + session.uploaderId() + "/" + session.id() + "/" + index;
    }

    private UploadSession required(UploadSession session) {
        if (session == null) throw new ResponseStatusException(HttpStatus.NOT_FOUND, "上传会话不存在或已过期");
        return session;
    }

    private static ResponseStatusException invalid(String message) {
        return new ResponseStatusException(HttpStatus.BAD_REQUEST, message);
    }

    private static ResponseStatusException conflict(String message) {
        return new ResponseStatusException(HttpStatus.CONFLICT, message);
    }
}
