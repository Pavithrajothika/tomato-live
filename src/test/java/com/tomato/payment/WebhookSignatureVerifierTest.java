package com.tomato.payment;

import com.tomato.common.exception.UnauthorizedException;
import com.tomato.config.AppProperties;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class WebhookSignatureVerifierTest {

    private static final String SECRET = "whsec_unit_test_secret";
    private static final Instant FIXED_NOW = Instant.ofEpochSecond(1_766_742_000L);
    private static final String SAMPLE_BODY = """
            {"id":"pay_test_001","type":"payment.succeeded","data":{"order_id":"11111111-1111-1111-1111-111111111111","amount":200}}""";

    private WebhookSignatureVerifier verifier;

    @BeforeEach
    void setUp() {
        AppProperties properties = new AppProperties(
                new AppProperties.JwtProperties("jwt-secret-must-be-at-least-32-characters-long", 3600, "tomato-live"),
                new AppProperties.PaymentProperties(SECRET, 300),
                null, null, null, null
        );
        verifier = new WebhookSignatureVerifier(properties, Clock.fixed(FIXED_NOW, ZoneOffset.UTC));
    }

    @Test
    void acceptsValidSignatureWithinTolerance() {
        String header = verifier.sign(FIXED_NOW.getEpochSecond() - 10, SAMPLE_BODY);
        assertThatCode(() -> verifier.verify(SAMPLE_BODY, header)).doesNotThrowAnyException();
    }

    @Test
    void acceptsExactToleranceBoundary() {
        String header = verifier.sign(FIXED_NOW.getEpochSecond() - 300, SAMPLE_BODY);
        assertThatCode(() -> verifier.verify(SAMPLE_BODY, header)).doesNotThrowAnyException();
    }

    @Test
    void rejectsTamperedBodyEvenWhitespaceChange() {
        String header = verifier.sign(FIXED_NOW.getEpochSecond(), SAMPLE_BODY);
        assertThatThrownBy(() -> verifier.verify(SAMPLE_BODY + " ", header))
                .isInstanceOf(UnauthorizedException.class)
                .hasMessageContaining("Invalid webhook signature");
    }

    @Test
    void rejectsInvalidSignatureHex() {
        String header = "t=" + FIXED_NOW.getEpochSecond() + ",v1=" + "0".repeat(64);
        assertThatThrownBy(() -> verifier.verify(SAMPLE_BODY, header))
                .isInstanceOf(UnauthorizedException.class)
                .hasMessageContaining("Invalid webhook signature");
    }

    @Test
    void rejectsStaleTimestampInPastAndFuture() {
        String oldHeader = verifier.sign(FIXED_NOW.getEpochSecond() - 301, SAMPLE_BODY);
        assertThatThrownBy(() -> verifier.verify(SAMPLE_BODY, oldHeader))
                .isInstanceOf(UnauthorizedException.class)
                .hasMessageContaining("tolerance");

        String futureHeader = verifier.sign(FIXED_NOW.getEpochSecond() + 301, SAMPLE_BODY);
        assertThatThrownBy(() -> verifier.verify(SAMPLE_BODY, futureHeader))
                .isInstanceOf(UnauthorizedException.class)
                .hasMessageContaining("tolerance");
    }

    @Test
    void rejectsMissingOrMalformedHeader() {
        assertThatThrownBy(() -> verifier.verify(SAMPLE_BODY, null))
                .isInstanceOf(UnauthorizedException.class);
        assertThatThrownBy(() -> verifier.verify(SAMPLE_BODY, "v1=abc"))
                .isInstanceOf(UnauthorizedException.class);
        assertThatThrownBy(() -> verifier.verify(SAMPLE_BODY, "t=notanumber,v1=" + "a".repeat(64)))
                .isInstanceOf(UnauthorizedException.class);
    }
}
