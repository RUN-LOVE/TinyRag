package com.tinyrag.auth;

import com.tinyrag.db.UserRow;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

@RestController
@RequestMapping("/api/auth")
public class AuthController {
    private static final Logger log = LoggerFactory.getLogger(AuthController.class);
    private final AuthService service;

    public AuthController(AuthService service) {
        this.service = service;
    }

    public record Register(
            @NotBlank @Size(min = 2, max = 80) String name,
            @Email @NotBlank String email,
            @NotBlank @Size(min = 6, max = 100) String password) {
    }

    public record Login(@Email @NotBlank String email, @NotBlank String password) {
    }

    @PostMapping("/register")
    public AuthService.Session register(@Valid @RequestBody Register request) {
        AuthService.Session session = service.register(request.name(), request.email(), request.password());
        log.info("账号注册成功并创建默认工作区 userId={}", session.id());
        return session;
    }

    @PostMapping("/login")
    public AuthService.Session login(@Valid @RequestBody Login request) {
        AuthService.Session session = service.login(request.email(), request.password());
        log.info("账号登录成功 userId={}", session.id());
        return session;
    }

    @GetMapping("/me")
    public Map<String, String> me(HttpServletRequest request) {
        UserRow user = AuthFilter.current(request);
        return Map.of("id", user.id, "name", user.name, "email", user.email, "role", user.role);
    }

    @PostMapping("/logout")
    public void logout(HttpServletRequest request) {
        service.logout((String) request.getAttribute(AuthFilter.TOKEN_HASH));
        log.info("账号已退出 userId={}", AuthFilter.current(request).id);
    }
}
