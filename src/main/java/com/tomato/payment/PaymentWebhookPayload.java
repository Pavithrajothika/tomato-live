package com.tomato.payment;

import com.fasterxml.jackson.annotation.JsonProperty;
import jakarta.validation.Valid;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import java.math.BigDecimal;
import java.util.UUID;

public record PaymentWebhookPayload(
        @NotBlank(message = "Event id is required")
        @Size(max = 128, message = "Event id must not exceed 128 characters")
        String id,

        @NotBlank(message = "Event type is required")
        @Size(max = 100, message = "Event type must not exceed 100 characters")
        String type,

        @NotNull(message = "Event data is required")
        @Valid
        PaymentData data
) {
    public record PaymentData(
            @JsonProperty("order_id")
            @NotNull(message = "Order id is required")
            UUID orderId,

            @NotNull(message = "Payment amount is required")
            @DecimalMin(value = "0.01", message = "Payment amount must be greater than 0")
            BigDecimal amount
    ) {
    }
}
