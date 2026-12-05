package com.tinyrag.api;

import com.tinyrag.auth.AuthFilter;
import com.tinyrag.db.WorkspaceMapper;
import com.tinyrag.db.WorkspaceRow;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.UUID;

@RestController
@RequestMapping("/api/workspaces")
public class WorkspaceController {
    private static final Logger log = LoggerFactory.getLogger(WorkspaceController.class);
    private final WorkspaceMapper workspaces;

    public WorkspaceController(WorkspaceMapper workspaces) {
        this.workspaces = workspaces;
    }

    public record WorkspaceDto(String id, String name, String description, int memberCount) {
    }

    public record CreateWorkspace(@NotBlank @Size(max = 100) String name, String description) {
    }

    @GetMapping
    public List<WorkspaceDto> list(HttpServletRequest request) {
        String userId = AuthFilter.current(request).id;
        // 首版只有创建者。成员管理接入后，需要用真实成员数替换这里的 1。
        return workspaces.forUser(userId).stream()
                .map(row -> new WorkspaceDto(row.id, row.name, row.description, 1))
                .toList();
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    @Transactional
    public WorkspaceDto create(@Valid @RequestBody CreateWorkspace body, HttpServletRequest request) {
        String userId = AuthFilter.current(request).id;
        WorkspaceRow row = new WorkspaceRow();
        row.id = UUID.randomUUID().toString();
        row.ownerId = userId;
        row.name = body.name().trim();
        row.description = body.description() == null ? "" : body.description().trim();
        workspaces.insert(row);
        workspaces.addMember(row.id, userId, "owner");
        log.info("已写入工作区和创建者成员记录 workspaceId={} userId={}", row.id, userId);
        return new WorkspaceDto(row.id, row.name, row.description, 1);
    }
}
