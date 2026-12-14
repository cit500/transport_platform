package com.plantplatform.controller;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.plantplatform.config.AuthInterceptor;
import com.plantplatform.config.AuthProperties;
import com.plantplatform.service.AuthService;
import jakarta.servlet.http.Cookie;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.HandlerInterceptor;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.util.Map;

import static org.hamcrest.Matchers.containsString;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

class AuthControllerTest {

    @RestController
    @RequestMapping("/api/dashboard")
    static class StubProtectedController {
        @GetMapping("/bootstrap")
        public Map<String, Object> bootstrap() {
            return Map.of("ok", true);
        }
    }

    private AuthProperties props;
    private AuthService authService;
    private MockMvc mockMvc;

    @BeforeEach
    void setUp() {
        props = new AuthProperties();
        authService = new AuthService(props);
        AuthInterceptor delegate = new AuthInterceptor(authService, new ObjectMapper());
        HandlerInterceptor pathScopedInterceptor = new HandlerInterceptor() {
            @Override
            public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler) throws Exception {
                String uri = request.getRequestURI();
                if (uri.startsWith("/api/auth/")) {
                    return true;
                }
                return delegate.preHandle(request, response, handler);
            }
        };
        mockMvc = MockMvcBuilders.standaloneSetup(new AuthController(authService, props), new StubProtectedController())
                .addInterceptors(pathScopedInterceptor)
                .build();
    }

    @Test
    void unauthenticatedRequestsReturn401() throws Exception {
        mockMvc.perform(get("/api/auth/me"))
                .andExpect(status().isUnauthorized());

        mockMvc.perform(get("/api/dashboard/bootstrap"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.message").value("未登录或会话已过期，请先登录"));
    }

    @Test
    void v1LoginWithEmptyCredentialsSetsCookieAndAllowsProtectedAccessAndLogoutInvalidates() throws Exception {
        MvcResult loginResult = mockMvc.perform(post("/api/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"username\":\"\",\"password\":\"\"}"))
                .andExpect(status().isOk())
                .andExpect(header().string("Set-Cookie", containsString("PLANT_SESSION=")))
                .andExpect(header().string("Set-Cookie", containsString("HttpOnly")))
                .andExpect(jsonPath("$.user.username").value("admin"))
                .andExpect(jsonPath("$.user.role").value("ADMIN"))
                .andExpect(jsonPath("$.allowAnyLogin").value(true))
                .andReturn();

        Cookie sessionCookie = loginResult.getResponse().getCookie("PLANT_SESSION");
        assertNotNull(sessionCookie);

        mockMvc.perform(get("/api/auth/me").cookie(sessionCookie))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.user.username").value("admin"))
                .andExpect(jsonPath("$.user.role").value("ADMIN"));

        mockMvc.perform(get("/api/dashboard/bootstrap").cookie(sessionCookie))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.ok").value(true));

        mockMvc.perform(post("/api/auth/logout").cookie(sessionCookie))
                .andExpect(status().isNoContent())
                .andExpect(header().string("Set-Cookie", containsString("Max-Age=0")));

        mockMvc.perform(get("/api/auth/me").cookie(sessionCookie))
                .andExpect(status().isUnauthorized());

        mockMvc.perform(get("/api/dashboard/bootstrap").cookie(sessionCookie))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void strictModeRejectsWrongPasswordWith401() throws Exception {
        props.setAllowAnyLogin(false);
        props.setAdminPassword("top-secret");

        mockMvc.perform(post("/api/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"username\":\"admin\",\"password\":\"wrong\"}"))
                .andExpect(status().isUnauthorized());

        mockMvc.perform(post("/api/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"username\":\"admin\",\"password\":\"top-secret\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.user.role").value("ADMIN"))
                .andExpect(jsonPath("$.allowAnyLogin").value(false));
    }
}
