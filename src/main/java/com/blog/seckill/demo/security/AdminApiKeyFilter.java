package com.blog.seckill.demo.security;

import java.io.IOException;
import java.nio.charset.StandardCharsets;

import com.blog.seckill.demo.config.SeckillProperties;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.core.annotation.Order;
import org.springframework.lang.NonNull;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * 管理接口 API Key 鉴权（仅 Demo / 内网）。
 */
@Component
@Order(1)
public class AdminApiKeyFilter extends OncePerRequestFilter {

    public static final String HEADER_ADMIN_KEY = "X-Admin-Key";

    private final String adminApiKey;

    public AdminApiKeyFilter(SeckillProperties properties) {
        this.adminApiKey = properties.getSecurity().getAdminApiKey();
    }

    @Override
    protected boolean shouldNotFilter(@NonNull HttpServletRequest request) {
        String path = request.getRequestURI();
        return path == null || !path.startsWith("/api/admin");
    }

    @Override
    protected void doFilterInternal(
            @NonNull HttpServletRequest request,
            @NonNull HttpServletResponse response,
            @NonNull FilterChain filterChain) throws ServletException, IOException {
        String key = request.getHeader(HEADER_ADMIN_KEY);
        if (key == null || !java.security.MessageDigest.isEqual(
                adminApiKey.getBytes(StandardCharsets.UTF_8),
                key.getBytes(StandardCharsets.UTF_8))) {
            response.setStatus(HttpServletResponse.SC_UNAUTHORIZED);
            response.setContentType("application/json;charset=UTF-8");
            response.getWriter().write("{\"code\":401,\"msg\":\"admin api key required\"}");
            return;
        }
        filterChain.doFilter(request, response);
    }
}
