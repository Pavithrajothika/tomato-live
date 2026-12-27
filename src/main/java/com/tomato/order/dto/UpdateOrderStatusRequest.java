package com.tomato.order.dto;

import com.tomato.order.state.OrderStatus;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

public record UpdateOrderStatusRequest(
        @NotNull(message = "Target order status is required")
        OrderStatus status,

        @Size(max = 500, message = "Cancellation reason must not exceed 500 characters")
        String reason
) {
}
