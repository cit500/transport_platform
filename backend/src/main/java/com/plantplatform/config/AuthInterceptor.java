package com.plantplatform.config;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.plantplatform.service.AuthService;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.stereotype.Component;
import org.springframework.web.servlet.HandlerInterceptor;

import java.io.IOException;
import java.util.Map;
import java.util.Optional;

/** 校验所有受保护 /api/** 请求的登录会话与管理员权限。 */
@Component
public class AuthInterceptor implements HandlerInterceptor {

    public static final String ATTR_AUTH_SESSION = "authSession";

    private final AuthService authService;
    private final ObjectMapper objectMapper;

    public AuthInterceptor(AuthService authService, ObjectMapper objectMapper) {
        this.authService = authService;
        this.objectMapper = objectMapper;
    }

    @Override
    public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler) throws IOException {
        if ("OPTIONS".equalsIgnoreCase(request.getMethod())) {
            return true;
        }
        String token = authService.extractToken(request);
        Optional<AuthService.AuthSession> session = authService.authenticate(token);
        if (session.isEmpty()) {
            writeError(response, HttpServletResponse.SC_UNAUTHORIZED, "未登录或会话已过期，请先登录");
            return false;
        }
        if (!AuthService.ROLE_ADMIN.equals(session.get().user().role())) {
            writeError(response, HttpServletResponse.SC_FORBIDDEN, "无权访问该资源");
            return false;
        }
        request.setAttribute(ATTR_AUTH_SESSION, session.get());
        return true;
    }

    private void writeError(HttpServletResponse response, int status, String message) throws IOException {
        response.setStatus(status);
        response.setContentType("application/json;charset=UTF-8");
        response.getWriter().write(objectMapper.writeValueAsString(Map.of("message", message)));
    }
}
