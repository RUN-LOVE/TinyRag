package com.tinyrag.api;

import com.tinyrag.auth.AuthFilter;
import com.tinyrag.ingest.DocumentService;
import com.tinyrag.ingest.DocumentService.DocumentDto;
import jakarta.servlet.http.HttpServletRequest;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestPart;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.util.List;

@RestController
@RequestMapping("/api/workspaces/{workspaceId}/documents")
public class DocumentController {
    private static final Logger log = LoggerFactory.getLogger(DocumentController.class);
    private final DocumentService documents;

    public DocumentController(DocumentService documents) {
        this.documents = documents;
    }

    @GetMapping
    public List<DocumentDto> list(@PathVariable String workspaceId, HttpServletRequest request) {
        return documents.list(workspaceId, AuthFilter.current(request).id);
    }

    @PostMapping
    @ResponseStatus(HttpStatus.ACCEPTED)
    public DocumentDto upload(
            @PathVariable String workspaceId,
            @RequestPart("file") MultipartFile file,
            HttpServletRequest request) throws IOException {
        String userId = AuthFilter.current(request).id;
        DocumentDto document = documents.upload(workspaceId, userId, file);
        // 服务层事务提交后才记受理日志。重复上传也可能返回现有文档。
        log.info("文档上传已受理 documentId={} workspaceId={} userId={} kind={} sizeBytes={} status={}",
                document.id(), workspaceId, userId, document.kind(), document.sizeBytes(), document.status());
        return document;
    }

    @PostMapping("/{documentId}/retry")
    public void retry(
            @PathVariable String workspaceId, @PathVariable String documentId, HttpServletRequest request) {
        String userId = AuthFilter.current(request).id;
        documents.retry(workspaceId, documentId, userId);
        log.info("文档重新排队 documentId={} workspaceId={} userId={}", documentId, workspaceId, userId);
    }

    @DeleteMapping("/{documentId}")
    public void delete(
            @PathVariable String workspaceId, @PathVariable String documentId,
            HttpServletRequest request) throws IOException {
        String userId = AuthFilter.current(request).id;
        documents.delete(workspaceId, documentId, userId);
        log.info("文档已删除 documentId={} workspaceId={} userId={}", documentId, workspaceId, userId);
    }
}
