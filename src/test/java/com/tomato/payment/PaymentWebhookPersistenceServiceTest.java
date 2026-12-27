package com.tomato.payment;

import com.tomato.common.exception.ApiException;
import com.tomato.common.exception.ConflictException;
import com.tomato.common.exception.ResourceNotFoundException;
import com.tomato.order.entity.Order;
import com.tomato.order.entity.OrderItem;
import com.tomato.order.repository.OrderRepository;
import com.tomato.order.state.OrderStateMachine;
import com.tomato.order.state.OrderStatus;
import com.tomato.order.state.PaymentStatus;
import com.tomato.user.Role;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.test.util.ReflectionTestUtils;

import java.math.BigDecimal;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class PaymentWebhookPersistenceServiceTest {

    @Mock
    private OrderRepository orderRepository;

    @Mock
    private PaymentRepository paymentRepository;

    @Mock
    private WebhookEventRepository webhookEventRepository;

    private PaymentWebhookPersistenceService persistenceService;

    @BeforeEach
    void setUp() {
        persistenceService = new PaymentWebhookPersistenceService(
                orderRepository, paymentRepository, webhookEventRepository);
    }

    @Test
    void paymentSucceededUpdatesOrderAndAllowsAcceptance() {
        Order order = sampleOrder(new BigDecimal("200.00"), PaymentStatus.PENDING);
        OrderStateMachine stateMachine = new OrderStateMachine();

        // Confirm unpaid order cannot be accepted before webhook
        assertThatThrownBy(() -> stateMachine.validateTransition(
                order.getStatus(), OrderStatus.ACCEPTED, order.getPaymentStatus(), Role.RESTAURANT))
                .isInstanceOf(ConflictException.class);

        when(webhookEventRepository.existsByEventId("pay_test_001")).thenReturn(false);
        when(orderRepository.findByIdForUpdate(order.getId())).thenReturn(Optional.of(order));
        when(paymentRepository.save(any(Payment.class))).thenAnswer(inv -> inv.getArgument(0));
        when(orderRepository.save(any(Order.class))).thenAnswer(inv -> inv.getArgument(0));

        PaymentWebhookPayload payload = new PaymentWebhookPayload(
                "pay_test_001",
                "payment.succeeded",
                new PaymentWebhookPayload.PaymentData(order.getId(), new BigDecimal("200"))
        );

        PaymentWebhookResponse response = persistenceService.processEvent(payload, "{}");

        assertThat(response.received()).isTrue();
        assertThat(response.duplicate()).isFalse();
        assertThat(response.paymentStatus()).isEqualTo(PaymentStatus.SUCCEEDED);
        assertThat(order.getPaymentStatus()).isEqualTo(PaymentStatus.SUCCEEDED);

        ArgumentCaptor<WebhookEvent> eventCaptor = ArgumentCaptor.forClass(WebhookEvent.class);
        verify(webhookEventRepository).saveAndFlush(eventCaptor.capture());
        assertThat(eventCaptor.getValue().getEventId()).isEqualTo("pay_test_001");

        // Now restaurant can accept the order
        assertThatCode(() -> stateMachine.validateTransition(
                order.getStatus(), OrderStatus.ACCEPTED, order.getPaymentStatus(), Role.RESTAURANT))
                .doesNotThrowAnyException();
    }

    @Test
    void duplicateEventIdIsIgnoredWithoutUpdatingOrder() {
        UUID orderId = UUID.randomUUID();
        Payment existingPayment = new Payment(orderId, "pay_test_001", new BigDecimal("200.00"), PaymentStatus.SUCCEEDED);

        when(webhookEventRepository.existsByEventId("pay_test_001")).thenReturn(true);
        when(paymentRepository.findByEventId("pay_test_001")).thenReturn(Optional.of(existingPayment));

        PaymentWebhookPayload payload = new PaymentWebhookPayload(
                "pay_test_001",
                "payment.succeeded",
                new PaymentWebhookPayload.PaymentData(orderId, new BigDecimal("200"))
        );

        PaymentWebhookResponse response = persistenceService.processEvent(payload, "{}");

        assertThat(response.received()).isTrue();
        assertThat(response.duplicate()).isTrue();
        assertThat(response.paymentStatus()).isEqualTo(PaymentStatus.SUCCEEDED);
        verify(orderRepository, never()).findByIdForUpdate(any());
        verify(paymentRepository, never()).save(any());
    }

    @Test
    void rejectsUnknownOrder() {
        UUID missingOrderId = UUID.randomUUID();
        when(webhookEventRepository.existsByEventId("evt_missing")).thenReturn(false);
        when(orderRepository.findByIdForUpdate(missingOrderId)).thenReturn(Optional.empty());

        PaymentWebhookPayload payload = new PaymentWebhookPayload(
                "evt_missing",
                "payment.succeeded",
                new PaymentWebhookPayload.PaymentData(missingOrderId, new BigDecimal("200"))
        );

        assertThatThrownBy(() -> persistenceService.processEvent(payload, "{}"))
                .isInstanceOf(ResourceNotFoundException.class);
    }

    @Test
    void rejectsMismatchedAmountWith422() {
        Order order = sampleOrder(new BigDecimal("200.00"), PaymentStatus.PENDING);
        when(webhookEventRepository.existsByEventId("evt_bad_amt")).thenReturn(false);
        when(orderRepository.findByIdForUpdate(order.getId())).thenReturn(Optional.of(order));

        PaymentWebhookPayload payload = new PaymentWebhookPayload(
                "evt_bad_amt",
                "payment.succeeded",
                new PaymentWebhookPayload.PaymentData(order.getId(), new BigDecimal("199.99"))
        );

        assertThatThrownBy(() -> persistenceService.processEvent(payload, "{}"))
                .isInstanceOf(ApiException.class)
                .extracting(ex -> ((ApiException) ex).getStatus())
                .isEqualTo(HttpStatus.UNPROCESSABLE_ENTITY);
        verify(paymentRepository, never()).save(any());
    }

    @Test
    void rejectsUnsupportedEventTypeWith422() {
        when(webhookEventRepository.existsByEventId("evt_other")).thenReturn(false);

        PaymentWebhookPayload payload = new PaymentWebhookPayload(
                "evt_other",
                "payment.unknown",
                new PaymentWebhookPayload.PaymentData(UUID.randomUUID(), new BigDecimal("200"))
        );

        assertThatThrownBy(() -> persistenceService.processEvent(payload, "{}"))
                .isInstanceOf(ApiException.class)
                .extracting(ex -> ((ApiException) ex).getStatus())
                .isEqualTo(HttpStatus.UNPROCESSABLE_ENTITY);
    }

    @Test
    void rejectsSecondPaymentSucceededForAlreadyPaidOrder() {
        Order order = sampleOrder(new BigDecimal("200.00"), PaymentStatus.SUCCEEDED);
        when(webhookEventRepository.existsByEventId("evt_second")).thenReturn(false);
        when(orderRepository.findByIdForUpdate(order.getId())).thenReturn(Optional.of(order));

        PaymentWebhookPayload payload = new PaymentWebhookPayload(
                "evt_second",
                "payment.succeeded",
                new PaymentWebhookPayload.PaymentData(order.getId(), new BigDecimal("200"))
        );

        assertThatThrownBy(() -> persistenceService.processEvent(payload, "{}"))
                .isInstanceOf(ConflictException.class);
    }

    @Test
    void serviceHandlesConcurrentDuplicateConstraintViolation() {
        PaymentWebhookPersistenceService mockPersistence =
                org.mockito.Mockito.mock(PaymentWebhookPersistenceService.class);
        PaymentWebhookService service = new PaymentWebhookService(mockPersistence);
        UUID orderId = UUID.randomUUID();
        PaymentWebhookPayload payload = new PaymentWebhookPayload(
                "evt_race",
                "payment.succeeded",
                new PaymentWebhookPayload.PaymentData(orderId, new BigDecimal("200"))
        );

        when(mockPersistence.processEvent(payload, "{}"))
                .thenThrow(new DataIntegrityViolationException("duplicate event_id"));
        when(mockPersistence.buildDuplicateResponse("evt_race", orderId))
                .thenReturn(new PaymentWebhookResponse(
                        true, true, "evt_race", orderId, PaymentStatus.SUCCEEDED, "Duplicate webhook event ignored"));

        PaymentWebhookResponse response = service.handleWebhook(payload, "{}");
        assertThat(response.duplicate()).isTrue();
        assertThat(response.received()).isTrue();
    }

    private Order sampleOrder(BigDecimal total, PaymentStatus paymentStatus) {
        Order order = new Order(UUID.randomUUID(), UUID.randomUUID());
        ReflectionTestUtils.setField(order, "id", UUID.randomUUID());
        order.addItem(new OrderItem("Thali", 1, total));
        order.updatePaymentStatus(paymentStatus);
        return order;
    }
}
