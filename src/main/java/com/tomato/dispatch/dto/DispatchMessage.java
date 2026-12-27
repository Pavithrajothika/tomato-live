package com.tomato.dispatch.dto;

import java.util.UUID;

public record DispatchMessage(
        UUID eventId,
        UUID orderId,
        UUID restaurantId,
        int attempt
) {
}
