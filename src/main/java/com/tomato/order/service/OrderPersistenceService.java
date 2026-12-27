package com.tomato.order.service;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.tomato.common.exception.ApiException;
import com.tomato.common.exception.ConflictException;
import com.tomato.common.exception.ResourceNotFoundException;
import com.tomato.order.dto.CreateOrderRequest;
import com.tomato.order.dto.OrderItemRequest;
import com.tomato.order.dto.OrderResponse;
import com.tomato.order.entity.IdempotencyKeyRecord;
import com.tomato.order.entity.Order;
import com.tomato.order.entity.OrderItem;
import com.tomato.order.repository.IdempotencyKeyRepository;
import com.tomato.order.repository.OrderRepository;
import com.tomato.restaurant.Restaurant;
import com.tomato.restaurant.RestaurantRepository;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.Optional;
import java.util.UUID;

/**
 * Transactional persistence helper for idempotent order creation.
 * Separated from OrderService so DataIntegrityViolationException raised by concurrent
 * duplicate idempotency-key inserts can be caught outside the aborted transaction.
 */
@Service
public class OrderPersistenceService {

    private final OrderRepository orderRepository;
    private final RestaurantRepository restaurantRepository;
    private final IdempotencyKeyRepository idempotencyKeyRepository;
    private final ObjectMapper objectMapper;

    public OrderPersistenceService(OrderRepository orderRepository,
                                   RestaurantRepository restaurantRepository,
                                   IdempotencyKeyRepository idempotencyKeyRepository,
                                   ObjectMapper objectMapper) {
        this.orderRepository = orderRepository;
        this.restaurantRepository = restaurantRepository;
        this.idempotencyKeyRepository = idempotencyKeyRepository;
        this.objectMapper = objectMapper;
    }

    @Transactional(readOnly = true)
    public Optional<OrderCreationResult> findExistingResult(UUID customerId,
                                                            String idempotencyKey,
                                                            String requestHash) {
        return idempotencyKeyRepository.findByIdempotencyKeyAndCustomerId(idempotencyKey, customerId)
                .map(record -> resolveExisting(record, requestHash));
    }

    @Transactional
    public OrderCreationResult createOrderWithIdempotency(UUID customerId,
                                                          String idempotencyKey,
                                                          String requestHash,
                                                          CreateOrderRequest request) {
        Optional<IdempotencyKeyRecord> existing =
                idempotencyKeyRepository.findByIdempotencyKeyAndCustomerId(idempotencyKey, customerId);
        if (existing.isPresent()) {
            return resolveExisting(existing.get(), requestHash);
        }

        Restaurant restaurant = restaurantRepository.findById(request.restaurantId())
                .orElseThrow(() -> new ResourceNotFoundException("Restaurant not found"));
        if (!restaurant.isActive()) {
            throw new ApiException(HttpStatus.UNPROCESSABLE_ENTITY, "Restaurant is not currently accepting orders");
        }

        Order order = new Order(customerId, restaurant.getId());
        for (OrderItemRequest itemRequest : request.items()) {
            OrderItem item = new OrderItem(
                    itemRequest.itemName().trim(),
                    itemRequest.quantity(),
                    itemRequest.unitPrice()
            );
            order.addItem(item);
        }

        Order savedOrder = orderRepository.save(order);
        OrderResponse response = OrderResponse.from(savedOrder);

        IdempotencyKeyRecord keyRecord = new IdempotencyKeyRecord(
                idempotencyKey,
                customerId,
                requestHash,
                savedOrder.getId(),
                HttpStatus.CREATED.value(),
                serialize(response)
        );
        idempotencyKeyRepository.saveAndFlush(keyRecord);

        return new OrderCreationResult(response, HttpStatus.CREATED.value(), false);
    }

    private OrderCreationResult resolveExisting(IdempotencyKeyRecord record, String requestHash) {
        if (!record.getRequestHash().equals(requestHash)) {
            throw new ConflictException(
                    "Idempotency-Key has already been used with a different request payload"
            );
        }
        OrderResponse response = deserialize(record.getResponseBody());
        return new OrderCreationResult(response, record.getResponseStatus(), true);
    }

    private String serialize(OrderResponse response) {
        try {
            return objectMapper.writeValueAsString(response);
        } catch (JsonProcessingException ex) {
            throw new IllegalStateException("Failed to serialize order response for idempotency store", ex);
        }
    }

    private OrderResponse deserialize(String json) {
        try {
            return objectMapper.readValue(json, OrderResponse.class);
        } catch (JsonProcessingException ex) {
            throw new IllegalStateException("Failed to deserialize cached idempotency order response", ex);
        }
    }
}
