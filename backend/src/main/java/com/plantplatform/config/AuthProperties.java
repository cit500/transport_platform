package com.plantplatform.config;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

/** 平台登录与会话认证配置。 */
@Component
@ConfigurationProperties(prefix = "app.auth")
public class AuthProperties {
    /** 初版开放登录开关：true 时留空或任意账号密码均可登录；false 时校验管理员账号密码。 */
    private boolean allowAnyLogin = true;
    private String defaultUsername = "admin";
    private String defaultDisplayName = "平台管理员";
    private String adminPassword = "admin123";
    private long sessionTimeoutMinutes = 480;
    private long maxSessionHours = 24;
    private String cookieName = "PLANT_SESSION";
    private boolean cookieSecure = false;

    public boolean isAllowAnyLogin() { return allowAnyLogin; }
    public void setAllowAnyLogin(boolean allowAnyLogin) { this.allowAnyLogin = allowAnyLogin; }

    public String getDefaultUsername() { return defaultUsername; }
    public void setDefaultUsername(String defaultUsername) { this.defaultUsername = defaultUsername; }

    public String getDefaultDisplayName() { return defaultDisplayName; }
    public void setDefaultDisplayName(String defaultDisplayName) { this.defaultDisplayName = defaultDisplayName; }

    public String getAdminPassword() { return adminPassword; }
    public void setAdminPassword(String adminPassword) { this.adminPassword = adminPassword; }

    public long getSessionTimeoutMinutes() { return sessionTimeoutMinutes; }
    public void setSessionTimeoutMinutes(long sessionTimeoutMinutes) { this.sessionTimeoutMinutes = sessionTimeoutMinutes; }

    public long getMaxSessionHours() { return maxSessionHours; }
    public void setMaxSessionHours(long maxSessionHours) { this.maxSessionHours = maxSessionHours; }

    public String getCookieName() { return cookieName; }
    public void setCookieName(String cookieName) { this.cookieName = cookieName; }

    public boolean isCookieSecure() { return cookieSecure; }
    public void setCookieSecure(boolean cookieSecure) { this.cookieSecure = cookieSecure; }
}
