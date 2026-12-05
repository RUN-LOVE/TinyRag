package com.tinyrag.auth;

import com.tinyrag.db.TokenMapper;
import com.tinyrag.db.UserMapper;
import com.tinyrag.db.UserRow;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;

@Component
public class AuthFilter extends OncePerRequestFilter {
    public static final String USER = "tinyrag.user";
    public static final String TOKEN_HASH = "tinyrag.tokenHash";
    private final TokenMapper tokens;
    private final UserMapper users;

    public AuthFilter(TokenMapper tokens, UserMapper users) {
        this.tokens = tokens;
        this.users = users;
    }

    @Override
    protected void doFilterInternal(
            HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        String path = request.getRequestURI();
        boolean publicAuthRoute = path.equals("/api/auth/register") || path.equals("/api/auth/login");
        if (!path.startsWith("/api/") || publicAuthRoute || request.getMethod().equals("OPTIONS")) {
            chain.doFilter(request, response);
            return;
        }
        String bearer = request.getHeader("Authorization");
        if (bearer != null && bearer.startsWith("Bearer ")) {
            // Mapper 只返回尚未过期的会话。Controller 从请求属性拿到已验证的用户。
            String hash = AuthService.sha256(bearer.substring(7));
            String userId = tokens.findUserId(hash);
            UserRow user = userId == null ? null : users.selectById(userId);
            if (user != null) {
                request.setAttribute(USER, user);
                request.setAttribute(TOKEN_HASH, hash);
                chain.doFilter(request, response);
                return;
            }
        }
        response.setStatus(HttpStatus.UNAUTHORIZED.value());
        response.setContentType("application/json;charset=UTF-8");
        response.getWriter().write("{\"error\":\"请先登录\"}");
    }

    public static UserRow current(HttpServletRequest request) {
        return (UserRow) request.getAttribute(USER);
    }
}
