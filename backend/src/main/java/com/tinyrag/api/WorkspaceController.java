package com.tinyrag.api;

import com.tinyrag.auth.AuthFilter;
import com.tinyrag.db.UserMapper;
import com.tinyrag.db.WorkspaceMapper;
import com.tinyrag.db.WorkspaceMapper.WorkspaceSummary;
import com.tinyrag.db.WorkspaceRow;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

import java.util.List;
import java.util.UUID;

@RestController
@RequestMapping("/api/workspaces")
public class WorkspaceController {
    private static final Logger log = LoggerFactory.getLogger(WorkspaceController.class);
    private final WorkspaceMapper workspaces;
    private final UserMapper users;

    public WorkspaceController(WorkspaceMapper workspaces, UserMapper users) {
        this.workspaces = workspaces;
        this.users = users;
    }

    public record CreateWorkspace(@NotBlank @Size(max = 100) String name, String description) {
    }

    public record AddMember(@Size(max = 80) String name, @Email @Size(max = 190) String email) {
    }

    public record MemberDto(String id, String name, String emailHint, String role) {
        // 允许通过用户名添加成员，避免借此获取其他账号的完整注册邮箱。
        static MemberDto of(String id, String name, String email, String role) {
            int at = email.lastIndexOf('@');
            String hint = at > 0 ? email.substring(0, 1) + "***" + email.substring(at) : "***";
            return new MemberDto(id, name, hint, role);
        }
    }

    @GetMapping
    public List<WorkspaceSummary> list(HttpServletRequest request) {
        return workspaces.forUser(AuthFilter.current(request).id);
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    @Transactional
    public WorkspaceSummary create(@Valid @RequestBody CreateWorkspace body, HttpServletRequest request) {
        String userId = AuthFilter.current(request).id;
        WorkspaceRow row = new WorkspaceRow();
        row.id = UUID.randomUUID().toString();
        row.ownerId = userId;
        row.name = body.name().trim();
        row.description = body.description() == null ? "" : body.description().trim();
        workspaces.insert(row);
        workspaces.addMember(row.id, userId, "owner");
        log.info("已写入工作区和创建者成员记录 workspaceId={} userId={}", row.id, userId);
        return new WorkspaceSummary(row.id, row.name, row.description, 1, "owner");
    }

    @GetMapping("/{workspaceId}/members")
    public List<MemberDto> members(@PathVariable String workspaceId, HttpServletRequest request) {
        requireOwner(workspaceId, AuthFilter.current(request).id);
        return workspaces.members(workspaceId).stream()
                .map(row -> MemberDto.of(row.id(), row.name(), row.email(), row.role()))
                .toList();
    }

    @PostMapping("/{workspaceId}/members")
    @ResponseStatus(HttpStatus.CREATED)
    @Transactional
    public MemberDto addMember(@PathVariable String workspaceId, @Valid @RequestBody AddMember body,
                               HttpServletRequest request) {
        String ownerId = AuthFilter.current(request).id;
        requireOwner(workspaceId, ownerId);
        String name = body.name() == null || body.name().isBlank() ? null : body.name().strip();
        String email = body.email() == null || body.email().isBlank() ? null : body.email().strip();
        if ((name == null) == (email == null)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "请填写用户名或注册邮箱中的一项");
        }

        List<UserMapper.MemberAccount> matches = users.findMemberAccounts(name, email);
        if (matches.isEmpty()) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "未找到该账号，请确认对方已注册");
        }
        if (matches.size() > 1) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "存在同名账号，请改用注册邮箱添加");
        }

        UserMapper.MemberAccount account = matches.getFirst();
        // 由主键约束兜底，重复点击或并发请求都只能添加一次。
        if (workspaces.addExistingUser(workspaceId, account.id()) != 1) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "该用户已经是工作区成员");
        }
        log.info("已添加工作区成员 workspaceId={} ownerId={} memberId={}", workspaceId, ownerId, account.id());
        return MemberDto.of(account.id(), account.name(), account.email(), "member");
    }

    @DeleteMapping("/{workspaceId}/members/{userId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @Transactional
    public void removeMember(@PathVariable String workspaceId, @PathVariable String userId,
                             HttpServletRequest request) {
        String ownerId = AuthFilter.current(request).id;
        requireOwner(workspaceId, ownerId);
        if (ownerId.equals(userId)) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "不能移除工作区拥有者");
        }
        // 只撤销当前工作区的成员关系，保留账号和私人问答记录。
        if (workspaces.removeMember(workspaceId, userId) != 1) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "该成员不在此工作区");
        }
        log.info("已移除工作区成员 workspaceId={} ownerId={} memberId={}", workspaceId, ownerId, userId);
    }

    private void requireOwner(String workspaceId, String userId) {
        // 用户创建个人工作区后全局角色也是 owner，必须按当前工作区判断。
        if (!workspaces.isOwner(workspaceId, userId)) {
            log.warn("拒绝非拥有者访问成员管理 userId={}", userId);
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "只有工作区拥有者可管理成员");
        }
    }
}
