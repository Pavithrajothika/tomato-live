package com.tomato.auth.controller;

import com.tomato.auth.dto.AuthResponse;
import com.tomato.auth.security.CurrentUserProvider;
import com.tomato.auth.security.JwtAuthenticationFilter;
import com.tomato.auth.security.JwtService;
import com.tomato.auth.security.RestAccessDeniedHandler;
import com.tomato.auth.security.RestAuthenticationEntryPoint;
import com.tomato.auth.service.AuthService;
import com.tomato.config.AppProperties;
import com.tomato.config.SecurityConfig;
import com.tomato.user.AdminUserController;
import com.tomato.user.Role;
import com.tomato.user.UserController;
import com.tomato.user.UserResponse;
import com.tomato.user.UserService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(controllers = {AuthController.class, UserController.class, AdminUserController.class})
@Import({
        SecurityConfig.class,
        JwtService.class,
        JwtAuthenticationFilter.class,
        RestAuthenticationEntryPoint.class,
        RestAccessDeniedHandler.class,
        CurrentUserProvider.class,
        AuthSecurityWebMvcTest.PropertiesConfig.class
})
@ActiveProfiles("test")
class AuthSecurityWebMvcTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private JwtService jwtService;

    @MockitoBean
    private AuthService authService;

    @MockitoBean
    private UserService userService;

    @Test
    void registerEndpointIsPublicAndReturns201() throws Exception {
        UUID userId = UUID.randomUUID();
        UserResponse user = new UserResponse(userId, "alice@tomato.test", "Alice", Role.CUSTOMER, true, Instant.now());
        when(authService.register(any())).thenReturn(AuthResponse.bearer("jwt-token", 86400, user));

        mockMvc.perform(post("/api/auth/register")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "email": "alice@tomato.test",
                                  "password": "Password123",
                                  "full_name": "Alice",
                                  "role": "CUSTOMER"
                                }
                                """))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.access_token").value("jwt-token"))
                .andExpect(jsonPath("$.token_type").value("Bearer"))
                .andExpect(jsonPath("$.user.role").value("CUSTOMER"));
    }

    @Test
    void registerRejectsInvalidPayloadWithConsistentErrorFormat() throws Exception {
        mockMvc.perform(post("/api/auth/register")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "email": "not-an-email",
                                  "password": "123",
                                  "full_name": "",
                                  "role": "CUSTOMER"
                                }
                                """))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.timestamp").exists())
                .andExpect(jsonPath("$.status").value(400))
                .andExpect(jsonPath("$.error").value("BAD_REQUEST"))
                .andExpect(jsonPath("$.message").isNotEmpty())
                .andExpect(jsonPath("$.path").value("/api/auth/register"));
    }

    @Test
    void unauthenticatedAccessReturns401Json() throws Exception {
        mockMvc.perform(get("/api/users/me"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.status").value(401))
                .andExpect(jsonPath("$.error").value("UNAUTHORIZED"))
                .andExpect(jsonPath("$.path").value("/api/users/me"));
    }

    @Test
    void invalidJwtReturns401Json() throws Exception {
        mockMvc.perform(get("/api/users/me")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer invalid.token.value"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.status").value(401))
                .andExpect(jsonPath("$.error").value("UNAUTHORIZED"));
    }

    @Test
    void validJwtAccessesOwnProfile() throws Exception {
        UUID userId = UUID.randomUUID();
        String token = jwtService.generateToken(userId, "alice@tomato.test", Role.CUSTOMER);
        UserResponse profile = new UserResponse(userId, "alice@tomato.test", "Alice", Role.CUSTOMER, true, Instant.now());
        when(userService.getProfile(userId)).thenReturn(profile);

        mockMvc.perform(get("/api/users/me")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(userId.toString()))
                .andExpect(jsonPath("$.email").value("alice@tomato.test"))
                .andExpect(jsonPath("$.role").value("CUSTOMER"));
    }

    @Test
    void customerCannotAccessAdminEndpoint() throws Exception {
        String customerToken = jwtService.generateToken(UUID.randomUUID(), "alice@tomato.test", Role.CUSTOMER);

        mockMvc.perform(get("/api/admin/users")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + customerToken))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.status").value(403))
                .andExpect(jsonPath("$.error").value("FORBIDDEN"))
                .andExpect(jsonPath("$.path").value("/api/admin/users"));
    }

    @Test
    void adminCanAccessAdminEndpoint() throws Exception {
        UUID adminId = UUID.randomUUID();
        String adminToken = jwtService.generateToken(adminId, "admin@tomato.test", Role.ADMIN);
        when(userService.listUsers(null)).thenReturn(List.of(
                new UserResponse(adminId, "admin@tomato.test", "Admin", Role.ADMIN, true, Instant.now())
        ));

        mockMvc.perform(get("/api/admin/users")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].role").value("ADMIN"));
    }

    @EnableConfigurationProperties(AppProperties.class)
    static class PropertiesConfig {
    }
}
