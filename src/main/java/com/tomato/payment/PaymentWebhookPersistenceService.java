package com.tomato.payment;

import com.tomato.common.exception.ApiException;
import com.tomato.common.exception.ConflictException;
import com.tomato.common.exception.ResourceNotFoundException;
import com.tomato.order.entity.Order;
import com.tomato.order.repository.OrderRepository;
import com.tomato.order.state.PaymentStatus;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.UUID;

/**
 * Transactional persistence boundary for payment webhook processing.
 * Separated from PaymentWebhookService so unique-constraint violations from concurrent
 * duplicate webhook deliveries can be caught outside the aborted transaction.
 */
@Service
public class PaymentWebhookPersistenceService {

    public static final String EVENT_PAYMENT_SUCCEEDED = "payment.succeeded";
    public static final String EVENT_PAYMENT_FAILED = "payment.failed";

    private final OrderRepository orderRepository;
    private final PaymentRepository paymentRepository;
    private final WebhookEventRepository webhookEventRepository;

    public PaymentWebhookPersistenceService(OrderRepository orderRepository,
                                            PaymentRepository paymentRepository,
                                            WebhookEventRepository webhookEventRepository) {
        this.orderRepository = orderRepository;
        this.paymentRepository = paymentRepository;
        this.webhookEventRepository = webhookEventRepository;
    }

    @Transactional(readOnly = true)
    public PaymentWebhookResponse buildDuplicateResponse(String eventId, UUID fallbackOrderId) {
        Payment existingPayment = paymentRepository.findByEventId(eventId).orElse(null);
        UUID orderId = existingPayment != null ? existingPayment.getOrderId() : fallbackOrderId;
        PaymentStatus status = existingPayment != null ? existingPayment.getStatus() : null;
        return new PaymentWebhookResponse(
                true, true, eventId, orderId, status, "Duplicate webhook event ignored"
        );
    }

    @Transactional
    public PaymentWebhookResponse processEvent(PaymentWebhookPayload payload, String rawBody) {
        String eventId = payload.id().trim();
        String eventType = payload.type().trim();
        UUID orderId = payload.data().orderId();
        BigDecimal amount = payload.data().amount().setScale(2, RoundingMode.HALF_UP);

        if (webhookEventRepository.existsByEventId(eventId)) {
            return buildDuplicateResponse(eventId, orderId);
        }

        if (!EVENT_PAYMENT_SUCCEEDED.equals(eventType) && !EVENT_PAYMENT_FAILED.equals(eventType)) {
            throw new ApiException(
                    HttpStatus.UNPROCESSABLE_ENTITY,
                    "Unsupported payment webhook event type: " + eventType
            );
        }

        Order order = orderRepository.findByIdForUpdate(orderId)
                .orElseThrow(() -> new ResourceNotFoundException("Order not found"));

        if (amount.compareTo(order.getTotal()) != 0) {
            throw new ApiException(
                    HttpStatus.UNPROCESSABLE_ENTITY,
                    "Payment amount " + amount.toPlainString()
                            + " does not match order total " + order.getTotal().toPlainString()
            );
        }

        PaymentStatus resultingStatus = switch (eventType) {
            case EVENT_PAYMENT_SUCCEEDED -> {
                if (order.getPaymentStatus() == PaymentStatus.SUCCEEDED) {
                    throw new ConflictException("Order payment has already succeeded");
                }
                yield PaymentStatus.SUCCEEDED;
            }
            case EVENT_PAYMENT_FAILED -> {
                if (order.getPaymentStatus() == PaymentStatus.SUCCEEDED) {
                    throw new ConflictException("Cannot mark an already paid order as FAILED");
                }
                yield PaymentStatus.FAILED;
            }
            default -> throw new ApiException(
                    HttpStatus.UNPROCESSABLE_ENTITY,
                    "Unsupported payment webhook event type: " + eventType
            );
        };

        // Persist event ID first with flush so uk_webhook_events_event_id serializes concurrent replays.
        webhookEventRepository.saveAndFlush(new WebhookEvent(eventId, eventType, rawBody));

        paymentRepository.save(new Payment(order.getId(), eventId, amount, resultingStatus));
        order.updatePaymentStatus(resultingStatus);
        orderRepository.save(order);

        return new PaymentWebhookResponse(
                true, false, eventId, order.getId(), resultingStatus, "Payment event processed"
        );
    }
}
