package com.tomato.order.dto;

import com.fasterxml.jackson.annotation.JsonProperty;
import com.tomato.order.entity.Order;
import com.tomato.order.state.OrderStatus;
import com.tomato.order.state.PaymentStatus;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

public record OrderResponse(
        UUID id,
        @JsonProperty("customer_id") UUID customerId,
        @JsonProperty("restaurant_id") UUID restaurantId,
        List<OrderItemResponse> items,
        BigDecimal total,
        OrderStatus status,
        @JsonProperty("payment_status") PaymentStatus paymentStatus,
        @JsonProperty("assigned_rider_id") UUID assignedRiderId,
        @JsonProperty("cancellation_reason") String cancellationReason,
        @JsonProperty("created_at") Instant createdAt,
        @JsonProperty("updated_at") Instant updatedAt
) {
    public static OrderResponse from(Order order) {
        List<OrderItemResponse> itemResponses = order.getItems().stream()
                .map(OrderItemResponse::from)
                .toList();
        return new OrderResponse(
                order.getId(),
                order.getCustomerId(),
                order.getRestaurantId(),
                itemResponses,
                order.getTotal(),
                order.getStatus(),
                order.getPaymentStatus(),
                order.getAssignedRiderId(),
                order.getCancellationReason(),
                order.getCreatedAt(),
                order.getUpdatedAt()
        );
    }
}
