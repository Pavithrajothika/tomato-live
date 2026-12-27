package com.tomato.auth.security;

import com.tomato.config.AppProperties;
import com.tomato.user.Role;
import org.junit.jupiter.api.Test;

import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class JwtServiceTest {

    private static final String SECRET = "unit-test-jwt-secret-key-at-least-32-characters-long";

    private JwtService createJwtService(String secret, long expirationSeconds, String issuer) {
        AppProperties properties = new AppProperties(
                new AppProperties.JwtProperties(secret, expirationSeconds, issuer),
                new AppProperties.PaymentProperties("whsec_test", 300),
                null, null, null, null
        );
        return new JwtService(properties);
    }

    @Test
    void generatesAndValidatesToken() {
        JwtService jwtService = createJwtService(SECRET, 3600, "tomato-live");
        UUID userId = UUID.randomUUID();

        String token = jwtService.generateToken(userId, "alice@tomato.test", Role.CUSTOMER);
        Optional<AuthenticatedUser> parsed = jwtService.parseAndValidate(token);

        assertThat(parsed).isPresent();
        assertThat(parsed.get().id()).isEqualTo(userId);
        assertThat(parsed.get().email()).isEqualTo("alice@tomato.test");
        assertThat(parsed.get().role()).isEqualTo(Role.CUSTOMER);
    }

    @Test
    void rejectsTamperedToken() {
        JwtService jwtService = createJwtService(SECRET, 3600, "tomato-live");
        String token = jwtService.generateToken(UUID.randomUUID(), "alice@tomato.test", Role.CUSTOMER);
        String tampered = token.substring(0, token.length() - 2) + "xx";

        assertThat(jwtService.parseAndValidate(tampered)).isEmpty();
    }

    @Test
    void rejectsTokenFromDifferentIssuer() {
        JwtService issuerA = createJwtService(SECRET, 3600, "issuer-a");
        JwtService issuerB = createJwtService(SECRET, 3600, "issuer-b");

        String token = issuerA.generateToken(UUID.randomUUID(), "bob@tomato.test", Role.RIDER);
        assertThat(issuerB.parseAndValidate(token)).isEmpty();
    }

    @Test
    void rejectsTokenSignedWithDifferentSecret() {
        JwtService serviceA = createJwtService(SECRET, 3600, "tomato-live");
        JwtService serviceB = createJwtService(
                "another-completely-different-secret-key-32-chars!!", 3600, "tomato-live");

        String token = serviceA.generateToken(UUID.randomUUID(), "bob@tomato.test", Role.RESTAURANT);
        assertThat(serviceB.parseAndValidate(token)).isEmpty();
    }

    @Test
    void rejectsBlankOrMalformedToken() {
        JwtService jwtService = createJwtService(SECRET, 3600, "tomato-live");

        assertThat(jwtService.parseAndValidate(null)).isEmpty();
        assertThat(jwtService.parseAndValidate("   ")).isEmpty();
        assertThat(jwtService.parseAndValidate("not.a.jwt")).isEmpty();
    }

    @Test
    void rejectsShortSecret() {
        assertThatThrownBy(() -> createJwtService("too-short", 3600, "tomato-live"))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("32 bytes");
    }
}
