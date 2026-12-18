package com.tinyrag.api;

import com.tinyrag.auth.AuthFilter;
import com.tinyrag.ingest.IngestFailureService;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

@RestController
@RequestMapping("/api/admin/ingest-failures")
public class IngestAdminController {
    private final IngestFailureService failures;

    public IngestAdminController(IngestFailureService failures) {
        this.failures = failures;
    }

    @GetMapping
    public IngestFailureService.Page list(@RequestParam(defaultValue = "false") boolean pending,
                                          @RequestParam(defaultValue = "1") int page, HttpServletRequest request) {
        adminId(request);
        return failures.page(pending, page);
    }

    @PostMapping("/{id}/replay")
    @ResponseStatus(HttpStatus.ACCEPTED)
    public void replay(@PathVariable String id, HttpServletRequest request) {
        failures.replay(id, adminId(request));
    }

    private String adminId(HttpServletRequest request) {
        // 平台角色由 AuthFilter 按令牌查库，工作区拥有者只可操作自己的文档。
        var user = AuthFilter.current(request);
        if (!"admin".equals(user.role)) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "仅平台管理员可管理失败任务");
        }
        return user.id;
    }
}
