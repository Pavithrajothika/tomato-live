package com.tomato.auth.service;

import com.tomato.auth.dto.AuthResponse;
import com.tomato.auth.dto.LoginRequest;
import com.tomato.auth.dto.RegisterRequest;
import com.tomato.auth.security.JwtService;
import com.tomato.common.exception.ConflictException;
import com.tomato.common.exception.ForbiddenException;
import com.tomato.common.exception.UnauthorizedException;
import com.tomato.config.AppProperties;
import com.tomato.user.Role;
import com.tomato.user.User;
import com.tomato.user.UserRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class AuthServiceTest {

    @Mock
    private UserRepository userRepository;

    private PasswordEncoder passwordEncoder;
    private JwtService jwtService;
    private AuthService authService;

    @BeforeEach
    void setUp() {
        passwordEncoder = new BCryptPasswordEncoder();
        AppProperties properties = new AppProperties(
                new AppProperties.JwtProperties(
                        "auth-service-test-jwt-secret-key-at-least-32-chars", 3600, "tomato-live"),
                new AppProperties.PaymentProperties("whsec_test", 300),
                null, null, null, null
        );
        jwtService = new JwtService(properties);
        authService = new AuthService(userRepository, passwordEncoder, jwtService);
    }

    @Test
    void registersUserWithNormalizedEmailAndBcryptPassword() {
        when(userRepository.existsByEmailIgnoreCase("alice@tomato.test")).thenReturn(false);
        when(userRepository.save(any(User.class))).thenAnswer(invocation -> {
            User u = invocation.getArgument(0);
            ReflectionTestUtils.setField(u, "id", UUID.randomUUID());
            return u;
        });

        AuthResponse response = authService.register(
                new RegisterRequest("  Alice@Tomato.Test ", "StrongPass123", "Alice", Role.CUSTOMER));

        ArgumentCaptor<User> captor = ArgumentCaptor.forClass(User.class);
        verify(userRepository).save(captor.capture());
        User saved = captor.getValue();

        assertThat(saved.getEmail()).isEqualTo("alice@tomato.test");
        assertThat(saved.getPasswordHash()).isNotEqualTo("StrongPass123");
        assertThat(passwordEncoder.matches("StrongPass123", saved.getPasswordHash())).isTrue();
        assertThat(response.tokenType()).isEqualTo("Bearer");
        assertThat(response.expiresIn()).isEqualTo(3600L);
        assertThat(jwtService.parseAndValidate(response.accessToken())).isPresent();
        assertThat(response.user().role()).isEqualTo(Role.CUSTOMER);
    }

    @Test
    void rejectsDuplicateEmailRegistration() {
        when(userRepository.existsByEmailIgnoreCase("dup@tomato.test")).thenReturn(true);

        assertThatThrownBy(() -> authService.register(
                new RegisterRequest("dup@tomato.test", "StrongPass123", "Dup", Role.CUSTOMER)))
                .isInstanceOf(ConflictException.class);
    }

    @Test
    void blocksAdminSelfRegistration() {
        assertThatThrownBy(() -> authService.register(
                new RegisterRequest("hacker@tomato.test", "StrongPass123", "Hacker", Role.ADMIN)))
                .isInstanceOf(ForbiddenException.class);
    }

    @Test
    void logsInValidUser() {
        User user = new User("rider@tomato.test", passwordEncoder.encode("RiderPass123"), "Rider One", Role.RIDER);
        ReflectionTestUtils.setField(user, "id", UUID.randomUUID());
        when(userRepository.findByEmailIgnoreCase("rider@tomato.test")).thenReturn(Optional.of(user));

        AuthResponse response = authService.login(new LoginRequest("RIDER@tomato.test", "RiderPass123"));

        assertThat(response.accessToken()).isNotBlank();
        assertThat(response.user().id()).isEqualTo(user.getId());
        assertThat(response.user().role()).isEqualTo(Role.RIDER);
    }

    @Test
    void rejectsWrongPassword() {
        User user = new User("rider@tomato.test", passwordEncoder.encode("RiderPass123"), "Rider One", Role.RIDER);
        ReflectionTestUtils.setField(user, "id", UUID.randomUUID());
        when(userRepository.findByEmailIgnoreCase("rider@tomato.test")).thenReturn(Optional.of(user));

        assertThatThrownBy(() -> authService.login(new LoginRequest("rider@tomato.test", "WrongPass")))
                .isInstanceOf(UnauthorizedException.class);
    }

    @Test
    void rejectsDisabledUserLogin() {
        User user = new User("disabled@tomato.test", passwordEncoder.encode("Pass12345"), "Disabled", Role.CUSTOMER);
        ReflectionTestUtils.setField(user, "id", UUID.randomUUID());
        user.setActive(false);
        when(userRepository.findByEmailIgnoreCase("disabled@tomato.test")).thenReturn(Optional.of(user));

        assertThatThrownBy(() -> authService.login(new LoginRequest("disabled@tomato.test", "Pass12345")))
                .isInstanceOf(ForbiddenException.class);
    }
}
