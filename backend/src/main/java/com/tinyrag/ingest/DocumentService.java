package com.tinyrag.ingest;

import com.tinyrag.db.DocumentMapper;
import com.tinyrag.db.DocumentRow;
import com.tinyrag.db.OutboxMapper;
import com.tinyrag.db.WorkspaceMapper;
import com.tinyrag.db.WorkspaceRow;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.server.ResponseStatusException;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.UUID;

@Service
public class DocumentService {
    private static final Logger log = LoggerFactory.getLogger(DocumentService.class);
    static final long MAX_UPLOAD_BYTES = 10L * 1024 * 1024;

    private final DocumentMapper documents;
    private final WorkspaceMapper workspaces;
    private final OutboxMapper outbox;
    private final UploadObjects objects;
    private final IngestFailureService failures;
    private final Path storageRoot;

    public DocumentService(
            DocumentMapper documents,
            WorkspaceMapper workspaces,
            OutboxMapper outbox,
            UploadObjects objects,
            IngestFailureService failures,
            @Value("${tinyrag.storage-path}") String storagePath) {
        this.documents = documents;
        this.workspaces = workspaces;
        this.outbox = outbox;
        this.objects = objects;
        this.failures = failures;
        this.storageRoot = Path.of(storagePath).toAbsolutePath().normalize();
    }

    public record DocumentDto(
            String id, String workspaceId, String name, String kind, long sizeBytes,
            String status, int chunks, String errorMessage, String uploadedAt) {
        static DocumentDto from(DocumentRow row) {
            int chunkCount = row.chunkCount == null ? 0 : row.chunkCount;
            String uploadedAt = row.createdAt == null ? "刚刚" : row.createdAt.toString();
            return new DocumentDto(
                    row.id, row.workspaceId, row.name, row.kind, row.sizeBytes,
                    row.status, chunkCount, row.errorMessage, uploadedAt);
        }
    }

    public List<DocumentDto> list(String workspaceId, String userId) {
        requireMember(workspaceId, userId);
        return documents.forWorkspace(workspaceId).stream().map(DocumentDto::from).toList();
    }

    @Transactional
    public DocumentDto upload(String workspaceId, String userId, MultipartFile file) throws IOException {
        requireOwner(workspaceId, userId);
        if (file.isEmpty() || file.getSize() > MAX_UPLOAD_BYTES) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "文件大小须在 1 B 至 10 MB 之间");
        }

        String originalName = file.getOriginalFilename();
        String name = originalName == null ? "" : Path.of(originalName).getFileName().toString();
        return register(workspaceId, userId, name, file.getBytes(), false);
    }

    // 直传与合并共用校验、去重、事务 Outbox。调用方已在本次事务中验证工作区拥有者。
    DocumentDto register(String workspaceId, String userId, String name, byte[] bytes, boolean remote) throws IOException {
        String kind = documentKind(name);
        validateContent(kind, bytes);

        // 去重范围限定在当前工作区，避免将其他工作区的文档关联给当前用户。
        String sha256 = sha256(bytes);
        documents.lockUpload(workspaceId + ":" + sha256);
        DocumentRow existing = documents.byHash(workspaceId, sha256);
        if (existing != null) {
            log.debug("重复上传复用现有文档 workspaceId={} documentId={}", workspaceId, existing.id);
            return DocumentDto.from(existing);
        }

        DocumentRow row = new DocumentRow();
        row.id = UUID.randomUUID().toString();
        row.workspaceId = workspaceId;
        row.uploaderId = userId;
        row.name = name;
        row.kind = kind;
        row.sizeBytes = (long) bytes.length;
        row.sha256 = sha256;
        // 原文件名只用于展示，磁盘路径使用系统生成的标识。
        row.storagePath = workspaceId + "/" + row.id + "." + kind.toLowerCase(Locale.ROOT);
        row.status = "PENDING";
        if (remote) row.storagePath = UploadObjects.PREFIX + "documents/" + row.storagePath;
        // 文件系统与对象存储不参与数据库事务，提交失败时补偿本次写入。
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override
            public void afterCompletion(int status) {
                if (status == STATUS_ROLLED_BACK) removeFile(row);
            }
        });
        try {
            if (remote) {
                objects.put(row.storagePath.substring(UploadObjects.PREFIX.length()), bytes);
            } else {
                Path target = storageRoot.resolve(row.storagePath).normalize();
                Files.createDirectories(target.getParent());
                Files.write(target, bytes);
            }
        } catch (IOException exception) {
            log.error("原文件保存失败 documentId={} workspaceId={} errorType={}",
                    row.id, workspaceId, exception.getClass().getSimpleName());
            throw exception;
        }

        try {
            // 文档和待投递任务在同一个数据库事务中写入，提交后才会被投递器读取。
            documents.insert(row);
            outbox.enqueue(row.id, 0);
        } catch (RuntimeException exception) {
            log.error("文档任务登记失败 documentId={} workspaceId={} errorType={}",
                    row.id, workspaceId, exception.getClass().getSimpleName());
            throw exception;
        }
        return DocumentDto.from(row);
    }

    @Transactional
    public void retry(String workspaceId, String documentId, String userId) {
        requireOwner(workspaceId, userId);
        DocumentRow row = requireDocument(workspaceId, documentId);
        failures.retry(row.id, row.processingAttempt, userId);
    }

    @Transactional
    public void delete(String workspaceId, String documentId, String userId) throws IOException {
        requireOwner(workspaceId, userId);
        DocumentRow row = requireDocument(workspaceId, documentId);
        // 数据库通过外键级联清理分块和投递记录，原文件需要单独删除。
        documents.deleteById(row.id);
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override
            public void afterCommit() {
                removeFile(row);
            }
        });
    }

    private void removeFile(DocumentRow row) {
        try {
            if (row.storagePath.startsWith(UploadObjects.PREFIX)) {
                objects.remove(row.storagePath.substring(UploadObjects.PREFIX.length()));
            } else {
                Files.deleteIfExists(storageRoot.resolve(row.storagePath).normalize());
            }
        } catch (IOException exception) {
            log.error("原文件删除失败 documentId={} workspaceId={} errorType={}",
                    row.id, row.workspaceId, exception.getClass().getSimpleName());
        }
    }

    static String documentKind(String name) {
        if (name.isBlank() || name.length() > 255 || name.contains("/") || name.contains("\\")
                || name.codePoints().anyMatch(Character::isISOControl)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "文件名无效");
        }
        String lowerCaseName = name.toLowerCase(Locale.ROOT);
        if (lowerCaseName.endsWith(".pdf")) {
            return "PDF";
        }
        if (lowerCaseName.endsWith(".md")) {
            return "MD";
        }
        if (lowerCaseName.endsWith(".txt")) {
            return "TXT";
        }
        throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "仅支持 PDF、MD、TXT");
    }

    private static void validateContent(String kind, byte[] bytes) {
        if (kind.equals("PDF")) {
            if (bytes.length < 5 || !new String(bytes, 0, 5, StandardCharsets.US_ASCII).equals("%PDF-")) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "PDF 文件内容无效");
            }
            return;
        }

        try {
            StandardCharsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(bytes));
        } catch (CharacterCodingException exception) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "文本文件须为 UTF-8 编码");
        }
    }

    static String sha256(byte[] bytes) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
        } catch (NoSuchAlgorithmException exception) {
            throw new IllegalStateException("JVM 不支持 SHA-256", exception);
        }
    }

    private DocumentRow requireDocument(String workspaceId, String documentId) {
        DocumentRow row = documents.selectById(documentId);
        if (row == null || !row.workspaceId.equals(workspaceId)) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "文档不存在");
        }
        return row;
    }

    private void requireMember(String workspaceId, String userId) {
        if (workspaces.memberCount(workspaceId, userId) == 0) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "工作区不存在");
        }
    }

    void requireOwner(String workspaceId, String userId) {
        WorkspaceRow row = workspaces.selectById(workspaceId);
        if (row == null || !row.ownerId.equals(userId)) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "只有工作区拥有者可上传或管理文档");
        }
    }
}
