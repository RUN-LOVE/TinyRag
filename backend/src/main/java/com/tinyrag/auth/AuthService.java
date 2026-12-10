package com.tinyrag.auth;

import com.tinyrag.db.TokenMapper;
import com.tinyrag.db.UserMapper;
import com.tinyrag.db.UserRow;
import com.tinyrag.db.WorkspaceMapper;
import com.tinyrag.db.WorkspaceRow;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.time.OffsetDateTime;
import java.util.Base64;
import java.util.HexFormat;
import java.util.UUID;

@Service
public class AuthService {
    private static final Logger log = LoggerFactory.getLogger(AuthService.class);
    private static final int SESSION_TOKEN_BYTES = 32;
    private static final int SESSION_TTL_DAYS = 7;

    private final UserMapper users;
    private final TokenMapper tokens;
    private final WorkspaceMapper workspaces;
    private final BCryptPasswordEncoder passwordEncoder = new BCryptPasswordEncoder();
    private final SecureRandom random = new SecureRandom();

    public AuthService(UserMapper users, TokenMapper tokens, WorkspaceMapper workspaces) {
        this.users = users;
        this.tokens = tokens;
        this.workspaces = workspaces;
    }

    @Transactional
    public Session register(String name, String email, String password) {
        String normalized = email.trim().toLowerCase();
        if (users.byEmail(normalized) != null) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "邮箱已注册");
        }

        UserRow user = new UserRow();
        user.id = UUID.randomUUID().toString();
        user.name = name.trim();
        user.email = normalized;
        user.passwordHash = passwordEncoder.encode(password);
        user.role = "owner";
        users.insert(user);

        // 新账号依赖默认工作区来上传文档，用户、工作区和成员记录一起提交。
        WorkspaceRow workspace = new WorkspaceRow();
        workspace.id = UUID.randomUUID().toString();
        workspace.ownerId = user.id;
        workspace.name = "我的知识库";
        workspace.description = "上传文档，开始建立知识库";
        workspaces.insert(workspace);
        workspaces.addMember(workspace.id, user.id, "owner");
        return issueSession(user);
    }

    public Session login(String email, String password) {
        UserRow user = users.byEmail(email.trim().toLowerCase());
        if (user == null || !passwordEncoder.matches(password, user.passwordHash)) {
            log.debug("登录失败，凭据校验未通过");
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "邮箱或密码错误");
        }
        return issueSession(user);
    }

    public void logout(String tokenHash) {
        // 每次登录签发独立凭证，退出只撤销当前会话。
        tokens.delete(tokenHash);
    }

    public UserRow findSessionUser(String tokenHash) {
        // 两种传输方式共用数据库的过期时间和注销检查。
        String userId = tokens.findUserId(tokenHash);
        return userId == null ? null : users.selectById(userId);
    }

    private Session issueSession(UserRow user) {
        byte[] randomBytes = new byte[SESSION_TOKEN_BYTES];
        random.nextBytes(randomBytes);
        String token = Base64.getUrlEncoder().withoutPadding().encodeToString(randomBytes);

        // 明文令牌只返回给客户端，数据库用摘要查找，降低凭证泄露风险。
        OffsetDateTime expiresAt = OffsetDateTime.now().plusDays(SESSION_TTL_DAYS);
        tokens.insert(sha256(token), user.id, expiresAt);
        return new Session(token, user.id, user.name, user.email, user.role);
    }

    public static String sha256(String value) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest);
        } catch (NoSuchAlgorithmException exception) {
            throw new IllegalStateException("JVM 不支持 SHA-256", exception);
        }
    }

    public record Session(String token, String id, String name, String email, String role) {
    }
}
