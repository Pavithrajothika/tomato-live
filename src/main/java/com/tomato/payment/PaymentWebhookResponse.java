package com.tomato.payment;

import com.fasterxml.jackson.annotation.JsonProperty;
import com.tomato.order.state.PaymentStatus;

import java.util.UUID;

public record PaymentWebhookResponse(
        boolean received,
        boolean duplicate,
        @JsonProperty("event_id") String eventId,
        @JsonProperty("order_id") UUID orderId,
        @JsonProperty("payment_status") PaymentStatus paymentStatus,
        String message
) {
}
