package com.tomato.order.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import com.tomato.auth.security.AuthenticatedUser;
import com.tomato.common.exception.ConflictException;
import com.tomato.common.exception.ForbiddenException;
import com.tomato.order.dto.CreateOrderRequest;
import com.tomato.order.dto.OrderItemRequest;
import com.tomato.order.dto.OrderResponse;
import com.tomato.order.dto.UpdateOrderStatusRequest;
import com.tomato.order.entity.Order;
import com.tomato.order.entity.OrderItem;
import com.tomato.order.entity.OutboxEvent;
import com.tomato.order.repository.OrderRepository;
import com.tomato.order.repository.OutboxEventRepository;
import com.tomato.order.state.OrderStateMachine;
import com.tomato.order.state.OrderStatus;
import com.tomato.order.state.PaymentStatus;
import com.tomato.restaurant.RestaurantRepository;
import com.tomato.user.Role;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.test.util.ReflectionTestUtils;

import java.math.BigDecimal;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class OrderServiceTest {

    @Mock
    private OrderRepository orderRepository;

    @Mock
    private RestaurantRepository restaurantRepository;

    @Mock
    private OutboxEventRepository outboxEventRepository;

    @Mock
    private OrderPersistenceService orderPersistenceService;

    private OrderService orderService;
    private ObjectMapper objectMapper;

    @BeforeEach
    void setUp() {
        objectMapper = new ObjectMapper().registerModule(new JavaTimeModule());
        orderService = new OrderService(
                orderRepository,
                restaurantRepository,
                outboxEventRepository,
                orderPersistenceService,
                new OrderStateMachine(),
                new RequestHasher(),
                objectMapper
        );
    }

    @Test
    void createOrderRejectsNonCustomer() {
        AuthenticatedUser restaurant = new AuthenticatedUser(UUID.randomUUID(), "rest@tomato.test", Role.RESTAURANT);
        CreateOrderRequest request = sampleCreateRequest(UUID.randomUUID());

        assertThatThrownBy(() -> orderService.createOrder(restaurant, "key-1", request))
                .isInstanceOf(ForbiddenException.class);
    }

    @Test
    void createOrderRejectsBlankIdempotencyKey() {
        AuthenticatedUser customer = new AuthenticatedUser(UUID.randomUUID(), "cust@tomato.test", Role.CUSTOMER);
        CreateOrderRequest request = sampleCreateRequest(UUID.randomUUID());

        assertThatThrownBy(() -> orderService.createOrder(customer, "   ", request))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void createOrderHandlesConcurrentDuplicateByReplayingWinner() {
        UUID customerId = UUID.randomUUID();
        UUID restaurantId = UUID.randomUUID();
        AuthenticatedUser customer = new AuthenticatedUser(customerId, "cust@tomato.test", Role.CUSTOMER);
        CreateOrderRequest request = sampleCreateRequest(restaurantId);

        OrderResponse winnerResponse = OrderResponse.from(sampleOrder(customerId, restaurantId, OrderStatus.PLACED, PaymentStatus.PENDING));
        OrderCreationResult replayedResult = new OrderCreationResult(winnerResponse, 201, true);

        when(orderPersistenceService.createOrderWithIdempotency(eq(customerId), eq("key-1"), any(), eq(request)))
                .thenThrow(new DataIntegrityViolationException("duplicate key"));
        when(orderPersistenceService.findExistingResult(eq(customerId), eq("key-1"), any()))
                .thenReturn(Optional.of(replayedResult));

        OrderCreationResult result = orderService.createOrder(customer, "key-1", request);
        assertThat(result.replayed()).isTrue();
        assertThat(result.httpStatus()).isEqualTo(201);
        assertThat(result.order().id()).isEqualTo(winnerResponse.id());
    }

    @Test
    void getOrderPreventsCustomerFromViewingAnotherCustomersOrder() {
        UUID ownerId = UUID.randomUUID();
        UUID otherCustomerId = UUID.randomUUID();
        Order order = sampleOrder(ownerId, UUID.randomUUID(), OrderStatus.PLACED, PaymentStatus.PENDING);

        when(orderRepository.findByIdWithItems(order.getId())).thenReturn(Optional.of(order));

        AuthenticatedUser otherCustomer = new AuthenticatedUser(otherCustomerId, "other@tomato.test", Role.CUSTOMER);
        assertThatThrownBy(() -> orderService.getOrder(otherCustomer, order.getId()))
                .isInstanceOf(ForbiddenException.class);
    }

    @Test
    void getOrderAllowsOwningRestaurantAndAssignedRiderAndAdmin() {
        UUID customerId = UUID.randomUUID();
        UUID restaurantId = UUID.randomUUID();
        UUID restaurantOwnerId = UUID.randomUUID();
        UUID riderId = UUID.randomUUID();
        Order order = sampleOrder(customerId, restaurantId, OrderStatus.READY, PaymentStatus.SUCCEEDED);
        order.assignRider(riderId);

        when(orderRepository.findByIdWithItems(order.getId())).thenReturn(Optional.of(order));
        when(restaurantRepository.existsByIdAndOwnerUserId(restaurantId, restaurantOwnerId)).thenReturn(true);

        assertThat(orderService.getOrder(
                new AuthenticatedUser(restaurantOwnerId, "r@tomato.test", Role.RESTAURANT), order.getId()).id())
                .isEqualTo(order.getId());
        assertThat(orderService.getOrder(
                new AuthenticatedUser(riderId, "d@tomato.test", Role.RIDER), order.getId()).id())
                .isEqualTo(order.getId());
        assertThat(orderService.getOrder(
                new AuthenticatedUser(UUID.randomUUID(), "a@tomato.test", Role.ADMIN), order.getId()).id())
                .isEqualTo(order.getId());
    }

    @Test
    void updateOrderStatusToReadyEnqueuesOutboxEvent() {
        UUID restaurantOwnerId = UUID.randomUUID();
        UUID restaurantId = UUID.randomUUID();
        Order order = sampleOrder(UUID.randomUUID(), restaurantId, OrderStatus.ACCEPTED, PaymentStatus.SUCCEEDED);

        when(orderRepository.findByIdForUpdate(order.getId())).thenReturn(Optional.of(order));
        when(restaurantRepository.existsByIdAndOwnerUserId(restaurantId, restaurantOwnerId)).thenReturn(true);
        when(orderRepository.save(any(Order.class))).thenAnswer(inv -> inv.getArgument(0));

        AuthenticatedUser restaurant = new AuthenticatedUser(restaurantOwnerId, "rest@tomato.test", Role.RESTAURANT);
        OrderResponse response = orderService.updateOrderStatus(
                restaurant, order.getId(), new UpdateOrderStatusRequest(OrderStatus.READY, null));

        assertThat(response.status()).isEqualTo(OrderStatus.READY);

        ArgumentCaptor<OutboxEvent> captor = ArgumentCaptor.forClass(OutboxEvent.class);
        verify(outboxEventRepository).save(captor.capture());
        OutboxEvent event = captor.getValue();
        assertThat(event.getAggregateType()).isEqualTo(OrderService.OUTBOX_AGGREGATE_ORDER);
        assertThat(event.getAggregateId()).isEqualTo(order.getId());
        assertThat(event.getEventType()).isEqualTo(OrderService.OUTBOX_EVENT_ORDER_READY);
        assertThat(event.getPayload()).contains(order.getId().toString());
    }

    @Test
    void updateOrderStatusRejectsAcceptingUnpaidOrder() {
        UUID restaurantOwnerId = UUID.randomUUID();
        UUID restaurantId = UUID.randomUUID();
        Order order = sampleOrder(UUID.randomUUID(), restaurantId, OrderStatus.PLACED, PaymentStatus.PENDING);

        when(orderRepository.findByIdForUpdate(order.getId())).thenReturn(Optional.of(order));
        when(restaurantRepository.existsByIdAndOwnerUserId(restaurantId, restaurantOwnerId)).thenReturn(true);

        AuthenticatedUser restaurant = new AuthenticatedUser(restaurantOwnerId, "rest@tomato.test", Role.RESTAURANT);
        assertThatThrownBy(() -> orderService.updateOrderStatus(
                restaurant, order.getId(), new UpdateOrderStatusRequest(OrderStatus.ACCEPTED, null)))
                .isInstanceOf(ConflictException.class);
    }

    private CreateOrderRequest sampleCreateRequest(UUID restaurantId) {
        return new CreateOrderRequest(restaurantId, List.of(
                new OrderItemRequest("Biryani", 2, new BigDecimal("125.00"))
        ));
    }

    private Order sampleOrder(UUID customerId, UUID restaurantId, OrderStatus status, PaymentStatus paymentStatus) {
        Order order = new Order(customerId, restaurantId);
        ReflectionTestUtils.setField(order, "id", UUID.randomUUID());
        OrderItem item = new OrderItem("Biryani", 2, new BigDecimal("125.00"));
        ReflectionTestUtils.setField(item, "id", UUID.randomUUID());
        order.addItem(item);
        order.updateStatus(status, null);
        order.updatePaymentStatus(paymentStatus);
        return order;
    }
}
