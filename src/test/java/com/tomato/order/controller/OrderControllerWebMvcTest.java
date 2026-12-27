package com.tomato.order.controller;

import com.tomato.auth.security.CurrentUserProvider;
import com.tomato.auth.security.JwtAuthenticationFilter;
import com.tomato.auth.security.JwtService;
import com.tomato.auth.security.RestAccessDeniedHandler;
import com.tomato.auth.security.RestAuthenticationEntryPoint;
import com.tomato.config.AppProperties;
import com.tomato.config.SecurityConfig;
import com.tomato.order.dto.OrderItemResponse;
import com.tomato.order.dto.OrderResponse;
import com.tomato.order.service.OrderCreationResult;
import com.tomato.order.service.OrderService;
import com.tomato.order.state.OrderStatus;
import com.tomato.order.state.PaymentStatus;
import com.tomato.user.Role;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(controllers = OrderController.class)
@Import({
        SecurityConfig.class,
        JwtService.class,
        JwtAuthenticationFilter.class,
        RestAuthenticationEntryPoint.class,
        RestAccessDeniedHandler.class,
        CurrentUserProvider.class,
        OrderControllerWebMvcTest.PropertiesConfig.class
})
@ActiveProfiles("test")
class OrderControllerWebMvcTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private JwtService jwtService;

    @MockitoBean
    private OrderService orderService;

    @Test
    void createOrderRequiresAuthentication() throws Exception {
        mockMvc.perform(post("/api/orders")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{}"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.status").value(401))
                .andExpect(jsonPath("$.error").value("UNAUTHORIZED"));
    }

    @Test
    void createOrderRequiresCustomerRole() throws Exception {
        String restaurantToken = jwtService.generateToken(UUID.randomUUID(), "r@tomato.test", Role.RESTAURANT);
        UUID restaurantId = UUID.randomUUID();

        mockMvc.perform(post("/api/orders")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + restaurantToken)
                        .header("Idempotency-Key", "key-123")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "restaurant_id": "%s",
                                  "items": [
                                    { "item_name": "Dosa", "quantity": 1, "unit_price": 100.00 }
                                  ]
                                }
                                """.formatted(restaurantId)))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.status").value(403))
                .andExpect(jsonPath("$.error").value("FORBIDDEN"));
    }

    @Test
    void createOrderRequiresIdempotencyKeyHeader() throws Exception {
        String customerToken = jwtService.generateToken(UUID.randomUUID(), "c@tomato.test", Role.CUSTOMER);
        UUID restaurantId = UUID.randomUUID();

        mockMvc.perform(post("/api/orders")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + customerToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "restaurant_id": "%s",
                                  "items": [
                                    { "item_name": "Dosa", "quantity": 1, "unit_price": 100.00 }
                                  ]
                                }
                                """.formatted(restaurantId)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.status").value(400))
                .andExpect(jsonPath("$.message").value("Missing required header: Idempotency-Key"));
    }

    @Test
    void createOrderReturns201WithExactFields() throws Exception {
        UUID customerId = UUID.randomUUID();
        UUID restaurantId = UUID.randomUUID();
        UUID orderId = UUID.randomUUID();
        String customerToken = jwtService.generateToken(customerId, "c@tomato.test", Role.CUSTOMER);

        OrderResponse response = new OrderResponse(
                orderId,
                customerId,
                restaurantId,
                List.of(new OrderItemResponse(UUID.randomUUID(), "Biryani", 2,
                        new BigDecimal("125.00"), new BigDecimal("250.00"))),
                new BigDecimal("250.00"),
                OrderStatus.PLACED,
                PaymentStatus.PENDING,
                null,
                null,
                Instant.now(),
                Instant.now()
        );
        when(orderService.createOrder(any(), eq("key-abc"), any()))
                .thenReturn(new OrderCreationResult(response, 201, false));

        mockMvc.perform(post("/api/orders")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + customerToken)
                        .header("Idempotency-Key", "key-abc")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "restaurant_id": "%s",
                                  "items": [
                                    { "item_name": "Biryani", "quantity": 2, "unit_price": 125.00 }
                                  ]
                                }
                                """.formatted(restaurantId)))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.id").value(orderId.toString()))
                .andExpect(jsonPath("$.customer_id").value(customerId.toString()))
                .andExpect(jsonPath("$.restaurant_id").value(restaurantId.toString()))
                .andExpect(jsonPath("$.status").value("PLACED"))
                .andExpect(jsonPath("$.payment_status").value("PENDING"))
                .andExpect(jsonPath("$.total").value(250.00))
                .andExpect(jsonPath("$.items[0].item_name").value("Biryani"));
    }

    @Test
    void getOrderReturns200() throws Exception {
        UUID customerId = UUID.randomUUID();
        UUID orderId = UUID.randomUUID();
        String customerToken = jwtService.generateToken(customerId, "c@tomato.test", Role.CUSTOMER);
        OrderResponse response = new OrderResponse(
                orderId, customerId, UUID.randomUUID(), List.of(),
                new BigDecimal("250.00"), OrderStatus.PLACED, PaymentStatus.PENDING,
                null, null, Instant.now(), Instant.now()
        );
        when(orderService.getOrder(any(), eq(orderId))).thenReturn(response);

        mockMvc.perform(get("/api/orders/{id}", orderId)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + customerToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(orderId.toString()))
                .andExpect(jsonPath("$.status").value("PLACED"));
    }

    @Test
    void updateOrderStatusReturns200() throws Exception {
        UUID restaurantUserId = UUID.randomUUID();
        UUID orderId = UUID.randomUUID();
        String restaurantToken = jwtService.generateToken(restaurantUserId, "r@tomato.test", Role.RESTAURANT);
        OrderResponse response = new OrderResponse(
                orderId, UUID.randomUUID(), UUID.randomUUID(), List.of(),
                new BigDecimal("250.00"), OrderStatus.READY, PaymentStatus.SUCCEEDED,
                null, null, Instant.now(), Instant.now()
        );
        when(orderService.updateOrderStatus(any(), eq(orderId), any())).thenReturn(response);

        mockMvc.perform(post("/api/orders/{id}/status", orderId)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + restaurantToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "status": "READY"
                                }
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("READY"));
    }

    @EnableConfigurationProperties(AppProperties.class)
    static class PropertiesConfig {
    }
}
