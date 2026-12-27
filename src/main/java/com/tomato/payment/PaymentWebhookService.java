package com.tomato.payment;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;

@Service
public class PaymentWebhookService {

    private static final Logger log = LoggerFactory.getLogger(PaymentWebhookService.class);

    private final PaymentWebhookPersistenceService persistenceService;

    public PaymentWebhookService(PaymentWebhookPersistenceService persistenceService) {
        this.persistenceService = persistenceService;
    }

    public PaymentWebhookResponse handleWebhook(PaymentWebhookPayload payload, String rawBody) {
        String eventId = payload.id().trim();
        try {
            PaymentWebhookResponse response = persistenceService.processEvent(payload, rawBody);
            if (response.duplicate()) {
                log.info("Ignored duplicate payment webhook event_id={}", eventId);
            } else {
                log.info("Processed payment webhook event_id={} type={} order_id={} status={}",
                        eventId, payload.type(), response.orderId(), response.paymentStatus());
            }
            return response;
        } catch (DataIntegrityViolationException ex) {
            log.info("Concurrent duplicate payment webhook event_id={} detected; returning idempotent response",
                    eventId);
            return persistenceService.buildDuplicateResponse(eventId, payload.data().orderId());
        }
    }
}
