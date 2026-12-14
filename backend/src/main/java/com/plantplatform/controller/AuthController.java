package com.plantplatform.controller;

import com.plantplatform.config.AuthProperties;
import com.plantplatform.service.AuthService;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseCookie;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;

/** 平台身份认证接口：登录、会话恢复与退出登录。 */
@RestController
@RequestMapping("/api/auth")
public class AuthController {

    private final AuthService authService;
    private final AuthProperties authProperties;

    public AuthController(AuthService authService, AuthProperties authProperties) {
        this.authService = authService;
        this.authProperties = authProperties;
    }

    public static class LoginRequest {
        private String username;
        private String password;

        public String getUsername() { return username; }
        public void setUsername(String username) { this.username = username; }
        public String getPassword() { return password; }
        public void setPassword(String password) { this.password = password; }
    }

    @PostMapping("/login")
    public ResponseEntity<Map<String, Object>> login(@RequestBody(required = false) LoginRequest body) {
        String username = body == null ? null : body.getUsername();
        String password = body == null ? null : body.getPassword();
        AuthService.AuthSession session = authService.login(username, password);
        ResponseCookie cookie = buildSessionCookie(
                session.token(),
                Duration.ofHours(Math.max(1L, authProperties.getMaxSessionHours()))
        );
        return ResponseEntity.ok()
                .header(HttpHeaders.SET_COOKIE, cookie.toString())
                .body(sessionPayload(session));
    }

    @GetMapping("/me")
    public ResponseEntity<Map<String, Object>> me(HttpServletRequest request) {
        String token = authService.extractToken(request);
        Optional<AuthService.AuthSession> session = authService.authenticate(token);
        if (session.isEmpty()) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED)
                    .body(Map.of("message", "未登录或会话已过期"));
        }
        return ResponseEntity.ok(sessionPayload(session.get()));
    }

    @PostMapping("/logout")
    public ResponseEntity<Void> logout(HttpServletRequest request) {
        String token = authService.extractToken(request);
        authService.logout(token);
        ResponseCookie clearCookie = buildSessionCookie("", Duration.ZERO);
        return ResponseEntity.noContent()
                .header(HttpHeaders.SET_COOKIE, clearCookie.toString())
                .build();
    }

    private Map<String, Object> sessionPayload(AuthService.AuthSession session) {
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("user", session.user());
        payload.put("expiresAt", session.expiresAt().toString());
        payload.put("allowAnyLogin", authProperties.isAllowAnyLogin());
        return payload;
    }

    private ResponseCookie buildSessionCookie(String value, Duration maxAge) {
        String cookieName = authProperties.getCookieName() == null || authProperties.getCookieName().isBlank()
                ? "PLANT_SESSION"
                : authProperties.getCookieName().trim();
        return ResponseCookie.from(cookieName, value)
                .httpOnly(true)
                .secure(authProperties.isCookieSecure())
                .path("/")
                .sameSite("Lax")
                .maxAge(maxAge)
                .build();
    }
}
