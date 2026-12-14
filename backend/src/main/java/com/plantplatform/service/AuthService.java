package com.plantplatform.service;

import com.plantplatform.config.AuthProperties;
import jakarta.servlet.http.Cookie;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

/** 轻量内存会话认证服务：支持初版免密直登与严格账号校验两种模式，全员统一为管理员角色。 */
@Service
public class AuthService {

    public static final String ROLE_ADMIN = "ADMIN";
    private static final List<String> ALL_PERMISSIONS = List.of("ALL");

    private final AuthProperties authProperties;
    private final Clock clock;
    private final SecureRandom secureRandom = new SecureRandom();
    private final ConcurrentHashMap<String, AuthSession> sessions = new ConcurrentHashMap<>();

    @Autowired
    public AuthService(AuthProperties authProperties) {
        this(authProperties, Clock.systemUTC());
    }

    public AuthService(AuthProperties authProperties, Clock clock) {
        this.authProperties = authProperties;
        this.clock = clock;
    }

    public record AuthUser(String id, String username, String displayName, String role, List<String> permissions) {}

    public record AuthSession(String token, AuthUser user, Instant createdAt, Instant lastAccessedAt, Instant expiresAt) {}

    public AuthSession login(String rawUsername, String rawPassword) {
        String trimmed = rawUsername == null ? "" : rawUsername.trim();
        String defaultUsername = nonBlankOr(authProperties.getDefaultUsername(), "admin");
        String defaultDisplayName = nonBlankOr(authProperties.getDefaultDisplayName(), "平台管理员");

        String username;
        String displayName;
        if (authProperties.isAllowAnyLogin()) {
            username = trimmed.isEmpty() ? defaultUsername : trimmed;
            displayName = trimmed.isEmpty() || trimmed.equals(defaultUsername) ? defaultDisplayName : trimmed;
        } else {
            String password = rawPassword == null ? "" : rawPassword;
            String expectedPassword = authProperties.getAdminPassword() == null ? "" : authProperties.getAdminPassword();
            boolean userMatch = !trimmed.isEmpty() && constantTimeEquals(trimmed, defaultUsername);
            boolean passMatch = !expectedPassword.isEmpty() && constantTimeEquals(password, expectedPassword);
            if (!userMatch || !passMatch) {
                throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "账号或密码错误");
            }
            username = trimmed;
            displayName = defaultDisplayName;
        }

        AuthUser user = new AuthUser("user-" + username, username, displayName, ROLE_ADMIN, ALL_PERMISSIONS);
        String token = generateToken();
        Instant now = clock.instant();
        Instant expiresAt = computeExpiresAt(now, now);
        AuthSession session = new AuthSession(token, user, now, now, expiresAt);
        sessions.put(token, session);
        return session;
    }

    public Optional<AuthSession> authenticate(String token) {
        if (token == null || token.isBlank()) {
            return Optional.empty();
        }
        AuthSession refreshed = sessions.computeIfPresent(token, (key, existing) -> {
            Instant now = clock.instant();
            Instant hardDeadline = existing.createdAt().plus(maxDuration());
            if (!now.isBefore(existing.expiresAt()) || !now.isBefore(hardDeadline)) {
                return null;
            }
            Instant nextExpiry = computeExpiresAt(now, existing.createdAt());
            return new AuthSession(existing.token(), existing.user(), existing.createdAt(), now, nextExpiry);
        });
        return Optional.ofNullable(refreshed);
    }

    public void logout(String token) {
        if (token != null && !token.isBlank()) {
            sessions.remove(token);
        }
    }

    public void clearAll() {
        sessions.clear();
    }

    public String extractToken(HttpServletRequest request) {
        if (request == null) {
            return null;
        }
        String authHeader = request.getHeader("Authorization");
        if (authHeader != null && authHeader.regionMatches(true, 0, "Bearer ", 0, 7)) {
            String bearer = authHeader.substring(7).trim();
            if (!bearer.isEmpty()) {
                return bearer;
            }
        }
        Cookie[] cookies = request.getCookies();
        if (cookies == null) {
            return null;
        }
        String cookieName = nonBlankOr(authProperties.getCookieName(), "PLANT_SESSION");
        for (Cookie cookie : cookies) {
            if (cookieName.equals(cookie.getName()) && cookie.getValue() != null && !cookie.getValue().isBlank()) {
                return cookie.getValue().trim();
            }
        }
        return null;
    }

    private Instant computeExpiresAt(Instant now, Instant createdAt) {
        Instant idleExpiry = now.plus(idleDuration());
        Instant hardDeadline = createdAt.plus(maxDuration());
        return idleExpiry.isBefore(hardDeadline) ? idleExpiry : hardDeadline;
    }

    private Duration idleDuration() {
        return Duration.ofMinutes(Math.max(1L, authProperties.getSessionTimeoutMinutes()));
    }

    private Duration maxDuration() {
        return Duration.ofHours(Math.max(1L, authProperties.getMaxSessionHours()));
    }

    private String generateToken() {
        byte[] bytes = new byte[32];
        secureRandom.nextBytes(bytes);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }

    private static boolean constantTimeEquals(String a, String b) {
        return MessageDigest.isEqual(a.getBytes(StandardCharsets.UTF_8), b.getBytes(StandardCharsets.UTF_8));
    }

    private static String nonBlankOr(String value, String fallback) {
        return value == null || value.isBlank() ? fallback : value.trim();
    }
}
