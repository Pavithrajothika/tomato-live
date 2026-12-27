package com.tomato.payment;

import com.tomato.common.exception.UnauthorizedException;
import com.tomato.config.AppProperties;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.time.Clock;
import java.util.HexFormat;
import java.util.Locale;

/**
 * Verifies payment webhook signatures formatted as:
 * {@code X-Signature: t=<unix_seconds>,v1=<hex HMAC-SHA256(secret, "<t>.<raw_request_body>")>}
 * using constant-time byte comparison and timestamp tolerance validation.
 */
@Component
public class WebhookSignatureVerifier {

    private static final String HMAC_ALGORITHM = "HmacSHA256";
    private static final int EXPECTED_SIGNATURE_HEX_LENGTH = 64;

    private final byte[] secretBytes;
    private final long toleranceSeconds;
    private final Clock clock;

    @Autowired
    public WebhookSignatureVerifier(AppProperties properties) {
        this(properties, Clock.systemUTC());
    }

    public WebhookSignatureVerifier(AppProperties properties, Clock clock) {
        AppProperties.PaymentProperties payment = properties.payment();
        if (payment == null || payment.webhookSecret() == null || payment.webhookSecret().isBlank()) {
            throw new IllegalStateException("Payment webhook secret (PAYMENT_WEBHOOK_SECRET) must be configured");
        }
        this.secretBytes = payment.webhookSecret().getBytes(StandardCharsets.UTF_8);
        this.toleranceSeconds = payment.toleranceSeconds();
        this.clock = clock;
    }

    public void verify(String rawBody, String signatureHeader) {
        if (signatureHeader == null || signatureHeader.isBlank()) {
            throw new UnauthorizedException("Missing X-Signature header");
        }
        ParsedSignature parsed = parseHeader(signatureHeader);

        long nowSeconds = clock.instant().getEpochSecond();
        if (Math.abs(nowSeconds - parsed.timestamp()) > toleranceSeconds) {
            throw new UnauthorizedException("Webhook timestamp is outside the allowed tolerance window");
        }

        byte[] expectedMac = computeHmacSha256(parsed.timestamp() + "." + (rawBody == null ? "" : rawBody));
        byte[] providedMac = parseHexSignature(parsed.signatureHex());

        if (!MessageDigest.isEqual(expectedMac, providedMac)) {
            throw new UnauthorizedException("Invalid webhook signature");
        }
    }

    public String sign(long timestampSeconds, String rawBody) {
        byte[] mac = computeHmacSha256(timestampSeconds + "." + (rawBody == null ? "" : rawBody));
        return "t=" + timestampSeconds + ",v1=" + HexFormat.of().formatHex(mac);
    }

    private ParsedSignature parseHeader(String header) {
        Long timestamp = null;
        String v1 = null;

        for (String part : header.split(",")) {
            String trimmed = part.trim();
            int eqIndex = trimmed.indexOf('=');
            if (eqIndex <= 0 || eqIndex == trimmed.length() - 1) {
                continue;
            }
            String key = trimmed.substring(0, eqIndex).trim();
            String value = trimmed.substring(eqIndex + 1).trim();

            if ("t".equals(key)) {
                if (timestamp != null) {
                    throw new UnauthorizedException("Malformed X-Signature header: duplicate timestamp");
                }
                try {
                    timestamp = Long.parseLong(value);
                } catch (NumberFormatException ex) {
                    throw new UnauthorizedException("Malformed X-Signature header: invalid timestamp");
                }
            } else if ("v1".equals(key)) {
                if (v1 != null) {
                    throw new UnauthorizedException("Malformed X-Signature header: duplicate v1 signature");
                }
                v1 = value.toLowerCase(Locale.ROOT);
            }
        }

        if (timestamp == null || v1 == null || v1.isBlank()) {
            throw new UnauthorizedException("Malformed X-Signature header: expected t=<unix>,v1=<hex>");
        }
        return new ParsedSignature(timestamp, v1);
    }

    private byte[] parseHexSignature(String hex) {
        if (hex.length() != EXPECTED_SIGNATURE_HEX_LENGTH) {
            throw new UnauthorizedException("Invalid webhook signature");
        }
        try {
            return HexFormat.of().parseHex(hex);
        } catch (IllegalArgumentException ex) {
            throw new UnauthorizedException("Invalid webhook signature");
        }
    }

    private byte[] computeHmacSha256(String signedPayload) {
        try {
            Mac mac = Mac.getInstance(HMAC_ALGORITHM);
            mac.init(new SecretKeySpec(secretBytes, HMAC_ALGORITHM));
            return mac.doFinal(signedPayload.getBytes(StandardCharsets.UTF_8));
        } catch (GeneralSecurityException ex) {
            throw new IllegalStateException("Failed to compute HMAC-SHA256 webhook signature", ex);
        }
    }

    private record ParsedSignature(long timestamp, String signatureHex) {
    }
}
