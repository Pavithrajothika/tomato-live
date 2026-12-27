package com.tomato.order.service;

import com.tomato.order.dto.OrderResponse;

public record OrderCreationResult(
        OrderResponse order,
        int httpStatus,
        boolean replayed
) {
}
