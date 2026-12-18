package com.tinyrag.api;

import com.tinyrag.auth.AuthFilter;
import com.tinyrag.ingest.DocumentService.DocumentDto;
import com.tinyrag.ingest.ResumableUploads;
import com.tinyrag.ingest.ResumableUploads.Progress;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;

import java.io.IOException;
import java.util.Map;
import org.springframework.web.multipart.MultipartFile;

@RestController
@RequestMapping("/api/workspaces/{workspaceId}/uploads")
public class UploadController {
    private static final Logger log = LoggerFactory.getLogger(UploadController.class);
    private final ResumableUploads uploads;

    public UploadController(ResumableUploads uploads) {
        this.uploads = uploads;
    }

    public record Start(@NotBlank String name, long sizeBytes, @NotBlank String sha256) {}

    @PostMapping
    public Progress start(@PathVariable String workspaceId, @Valid @RequestBody Start file,
                          HttpServletRequest request) throws IOException {
        return uploads.start(workspaceId, AuthFilter.current(request).id, file.name(), file.sizeBytes(), file.sha256());
    }

    @GetMapping("/{id}")
    public Progress status(@PathVariable String workspaceId, @PathVariable String id, HttpServletRequest request) {
        return uploads.status(workspaceId, AuthFilter.current(request).id, id);
    }

    @PutMapping("/{id}/parts/{index}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void part(@PathVariable String workspaceId, @PathVariable String id, @PathVariable int index,
                     @RequestHeader("X-Chunk-SHA256") String digest, @RequestPart("file") MultipartFile file,
                     HttpServletRequest request) throws IOException {
        uploads.part(workspaceId, AuthFilter.current(request).id, id, index, digest, file);
    }

    @PostMapping("/{id}/complete")
    @ResponseStatus(HttpStatus.ACCEPTED)
    public DocumentDto complete(@PathVariable String workspaceId, @PathVariable String id,
                                HttpServletRequest request) throws IOException {
        return uploads.complete(workspaceId, AuthFilter.current(request).id, id);
    }

    @ExceptionHandler({IOException.class, DataAccessResourceFailureException.class, org.springframework.dao.QueryTimeoutException.class})
    @ResponseStatus(HttpStatus.SERVICE_UNAVAILABLE)
    public Map<String, String> unavailable(Exception error, HttpServletRequest request) {
        log.warn("分片上传暂不可用 path={} errorType={}", request.getRequestURI(), error.getClass().getSimpleName());
        return Map.of("error", "上传服务暂不可用，请稍后继续上传");
    }
}
