package com.tomato.order.service;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.tomato.auth.security.AuthenticatedUser;
import com.tomato.common.exception.ConflictException;
import com.tomato.common.exception.ForbiddenException;
import com.tomato.common.exception.ResourceNotFoundException;
import com.tomato.order.dto.CreateOrderRequest;
import com.tomato.order.dto.OrderResponse;
import com.tomato.order.dto.UpdateOrderStatusRequest;
import com.tomato.order.entity.Order;
import com.tomato.order.entity.OutboxEvent;
import com.tomato.order.repository.OrderRepository;
import com.tomato.order.repository.OutboxEventRepository;
import com.tomato.order.state.OrderStateMachine;
import com.tomato.order.state.OrderStatus;
import com.tomato.restaurant.RestaurantRepository;
import com.tomato.user.Role;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;

@Service
public class OrderService {

    public static final String OUTBOX_AGGREGATE_ORDER = "ORDER";
    public static final String OUTBOX_EVENT_ORDER_READY = "ORDER_READY_FOR_DISPATCH";
    private static final int MAX_IDEMPOTENCY_KEY_LENGTH = 128;

    private static final Logger log = LoggerFactory.getLogger(OrderService.class);

    private final OrderRepository orderRepository;
    private final RestaurantRepository restaurantRepository;
    private final OutboxEventRepository outboxEventRepository;
    private final OrderPersistenceService orderPersistenceService;
    private final OrderStateMachine orderStateMachine;
    private final RequestHasher requestHasher;
    private final ObjectMapper objectMapper;

    public OrderService(OrderRepository orderRepository,
                        RestaurantRepository restaurantRepository,
                        OutboxEventRepository outboxEventRepository,
                        OrderPersistenceService orderPersistenceService,
                        OrderStateMachine orderStateMachine,
                        RequestHasher requestHasher,
                        ObjectMapper objectMapper) {
        this.orderRepository = orderRepository;
        this.restaurantRepository = restaurantRepository;
        this.outboxEventRepository = outboxEventRepository;
        this.orderPersistenceService = orderPersistenceService;
        this.orderStateMachine = orderStateMachine;
        this.requestHasher = requestHasher;
        this.objectMapper = objectMapper;
    }

    public OrderCreationResult createOrder(AuthenticatedUser actor,
                                           String rawIdempotencyKey,
                                           CreateOrderRequest request) {
        if (actor.role() != Role.CUSTOMER) {
            throw new ForbiddenException("Only customers can create orders");
        }

        String idempotencyKey = validateIdempotencyKey(rawIdempotencyKey);
        String requestHash = requestHasher.hashCreateOrderRequest(request);

        try {
            OrderCreationResult result = orderPersistenceService.createOrderWithIdempotency(
                    actor.id(), idempotencyKey, requestHash, request);
            if (result.replayed()) {
                log.info("Replayed idempotent order id={} for customer={}",
                        result.order().id(), actor.id());
            } else {
                log.info("Created order id={} customer={} restaurant={} total={}",
                        result.order().id(), actor.id(), result.order().restaurantId(), result.order().total());
            }
            return result;
        } catch (DataIntegrityViolationException ex) {
            // Concurrent request with the same (idempotency_key, customer_id) committed first.
            return orderPersistenceService.findExistingResult(actor.id(), idempotencyKey, requestHash)
                    .orElseThrow(() -> new ConflictException(
                            "Concurrent order creation conflict for the supplied Idempotency-Key"));
        }
    }

    @Transactional(readOnly = true)
    public OrderResponse getOrder(AuthenticatedUser actor, UUID orderId) {
        Order order = orderRepository.findByIdWithItems(orderId)
                .orElseThrow(() -> new ResourceNotFoundException("Order not found"));

        enforceOrderAccess(actor, order);
        return OrderResponse.from(order);
    }

    @Transactional
    public OrderResponse updateOrderStatus(AuthenticatedUser actor,
                                           UUID orderId,
                                           UpdateOrderStatusRequest request) {
        Order order = orderRepository.findByIdForUpdate(orderId)
                .orElseThrow(() -> new ResourceNotFoundException("Order not found"));

        enforceOrderAccess(actor, order);

        OrderStatus previousStatus = order.getStatus();
        OrderStatus targetStatus = request.status();

        orderStateMachine.validateTransition(
                previousStatus,
                targetStatus,
                order.getPaymentStatus(),
                actor.role()
        );

        order.updateStatus(targetStatus, request.reason());
        Order saved = orderRepository.save(order);

        if (targetStatus == OrderStatus.READY) {
            enqueueDispatchOutboxEvent(saved);
        }

        log.info("Order id={} transitioned {} -> {} by user={} role={}",
                saved.getId(), previousStatus, targetStatus, actor.id(), actor.role());
        return OrderResponse.from(saved);
    }

    private void enforceOrderAccess(AuthenticatedUser actor, Order order) {
        boolean authorized = switch (actor.role()) {
            case ADMIN -> true;
            case CUSTOMER -> order.getCustomerId().equals(actor.id());
            case RESTAURANT -> restaurantRepository.existsByIdAndOwnerUserId(
                    order.getRestaurantId(), actor.id());
            case RIDER -> actor.id().equals(order.getAssignedRiderId());
        };

        if (!authorized) {
            throw new ForbiddenException("You do not have permission to access this order");
        }
    }

    private void enqueueDispatchOutboxEvent(Order order) {
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("order_id", order.getId().toString());
        payload.put("restaurant_id", order.getRestaurantId().toString());
        payload.put("customer_id", order.getCustomerId().toString());
        payload.put("status", order.getStatus().name());
        payload.put("occurred_at", Instant.now().toString());

        try {
            String json = objectMapper.writeValueAsString(payload);
            OutboxEvent event = new OutboxEvent(
                    OUTBOX_AGGREGATE_ORDER,
                    order.getId(),
                    OUTBOX_EVENT_ORDER_READY,
                    json
            );
            outboxEventRepository.save(event);
            log.info("Enqueued outbox event {} for order id={}", OUTBOX_EVENT_ORDER_READY, order.getId());
        } catch (JsonProcessingException ex) {
            throw new IllegalStateException("Failed to serialize dispatch outbox event", ex);
        }
    }

    private String validateIdempotencyKey(String rawKey) {
        if (rawKey == null || rawKey.isBlank()) {
            throw new IllegalArgumentException("Idempotency-Key header must not be blank");
        }
        String trimmed = rawKey.trim();
        if (trimmed.length() > MAX_IDEMPOTENCY_KEY_LENGTH) {
            throw new IllegalArgumentException(
                    "Idempotency-Key header must not exceed " + MAX_IDEMPOTENCY_KEY_LENGTH + " characters"
            );
        }
        return trimmed;
    }
}
