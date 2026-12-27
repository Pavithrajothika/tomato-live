package com.tomato.order.service;

import com.tomato.order.dto.CreateOrderRequest;
import com.tomato.order.dto.OrderItemRequest;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

class RequestHasherTest {

    private final RequestHasher hasher = new RequestHasher();

    @Test
    void equivalentRequestsProduceIdenticalHash() {
        UUID restaurantId = UUID.randomUUID();
        CreateOrderRequest req1 = new CreateOrderRequest(restaurantId, List.of(
                new OrderItemRequest("Masala Dosa", 2, new BigDecimal("125.0"))
        ));
        CreateOrderRequest req2 = new CreateOrderRequest(restaurantId, List.of(
                new OrderItemRequest("  Masala Dosa  ", 2, new BigDecimal("125.00"))
        ));

        assertThat(hasher.hashCreateOrderRequest(req1))
                .isEqualTo(hasher.hashCreateOrderRequest(req2))
                .hasSize(64);
    }

    @Test
    void changedPayloadProducesDifferentHash() {
        UUID restaurantId = UUID.randomUUID();
        CreateOrderRequest base = new CreateOrderRequest(restaurantId, List.of(
                new OrderItemRequest("Masala Dosa", 2, new BigDecimal("125.00"))
        ));
        CreateOrderRequest differentQty = new CreateOrderRequest(restaurantId, List.of(
                new OrderItemRequest("Masala Dosa", 3, new BigDecimal("125.00"))
        ));
        CreateOrderRequest differentPrice = new CreateOrderRequest(restaurantId, List.of(
                new OrderItemRequest("Masala Dosa", 2, new BigDecimal("130.00"))
        ));
        CreateOrderRequest differentRestaurant = new CreateOrderRequest(UUID.randomUUID(), List.of(
                new OrderItemRequest("Masala Dosa", 2, new BigDecimal("125.00"))
        ));

        String baseHash = hasher.hashCreateOrderRequest(base);
        assertThat(hasher.hashCreateOrderRequest(differentQty)).isNotEqualTo(baseHash);
        assertThat(hasher.hashCreateOrderRequest(differentPrice)).isNotEqualTo(baseHash);
        assertThat(hasher.hashCreateOrderRequest(differentRestaurant)).isNotEqualTo(baseHash);
    }
}
