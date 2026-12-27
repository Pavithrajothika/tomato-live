package com.tomato.config;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Positive;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;
import org.springframework.validation.annotation.Validated;

@Validated
@ConfigurationProperties(prefix = "app")
public record AppProperties(
        @Valid JwtProperties jwt,
        @Valid PaymentProperties payment,
        @Valid DispatchProperties dispatch,
        @Valid TrackingProperties tracking,
        @Valid EvalProperties eval,
        @Valid AiProperties ai
) {

    public AppProperties {
        if (dispatch == null) {
            dispatch = new DispatchProperties(5.0, 30L, 60L, 5);
        }
        if (tracking == null) {
            tracking = new TrackingProperties(25.0);
        }
        if (eval == null) {
            eval = new EvalProperties(false);
        }
        if (ai == null) {
            ai = new AiProperties("https://api.openai.com/v1/chat/completions", "", "gpt-4o-mini", 15);
        }
    }

    public record JwtProperties(
            String secret,
            @DefaultValue("86400") @Positive long expirationSeconds,
            @DefaultValue("tomato-live") @NotBlank String issuer
    ) {
    }

    public record PaymentProperties(
            @NotBlank String webhookSecret,
            @DefaultValue("300") @Positive long toleranceSeconds
    ) {
    }

    public record DispatchProperties(
            @DefaultValue("5.0") @Positive double searchRadiusKm,
            @DefaultValue("30") @Positive long offerTtlSeconds,
            @DefaultValue("60") @Positive long riderOfflineAfterSeconds,
            @DefaultValue("5") @Min(1) int maxAttempts
    ) {
    }

    public record TrackingProperties(
            @DefaultValue("25.0") @Positive double estimatedRiderSpeedKmh
    ) {
    }

    public record EvalProperties(
            @DefaultValue("false") boolean actorsEnabled
    ) {
    }

    public record AiProperties(
            @DefaultValue("https://api.openai.com/v1/chat/completions") String providerUrl,
            String apiKey,
            @DefaultValue("gpt-4o-mini") String model,
            @DefaultValue("15") @Positive int timeoutSeconds
    ) {
    }
}
