package com.tomato.dispatch.worker;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.tomato.config.AppProperties;
import com.tomato.config.RabbitMqConfig;
import com.tomato.dispatch.dto.DispatchMessage;
import com.tomato.order.entity.OutboxEvent;
import com.tomato.order.entity.OutboxStatus;
import com.tomato.order.repository.OutboxEventRepository;
import com.tomato.order.service.OrderService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.UUID;

/**
 * Relays committed ORDER_READY_FOR_DISPATCH outbox rows to RabbitMQ asynchronously.
 * Guarantees dispatch events are not lost if RabbitMQ is temporarily unreachable during the HTTP commit.
 */
@Component
public class OutboxRelayScheduler {

    private static final Logger log = LoggerFactory.getLogger(OutboxRelayScheduler.class);

    private final OutboxEventRepository outboxEventRepository;
    private final RabbitTemplate rabbitTemplate;
    private final ObjectMapper objectMapper;
    private final int maxAttempts;

    public OutboxRelayScheduler(OutboxEventRepository outboxEventRepository,
                                RabbitTemplate rabbitTemplate,
                                ObjectMapper objectMapper,
                                AppProperties properties) {
        this.outboxEventRepository = outboxEventRepository;
        this.rabbitTemplate = rabbitTemplate;
        this.objectMapper = objectMapper;
        this.maxAttempts = properties.dispatch().maxAttempts();
    }

    @Scheduled(fixedDelayString = "${app.dispatch.outbox-poll-ms:1000}")
    @Transactional
    public void relayPendingEvents() {
        List<OutboxEvent> pendingEvents = outboxEventRepository
                .findTop100ByStatusOrderByCreatedAtAsc(OutboxStatus.PENDING);

        for (OutboxEvent event : pendingEvents) {
            if (!OrderService.OUTBOX_EVENT_ORDER_READY.equals(event.getEventType())) {
                continue;
            }
            try {
                JsonNode node = objectMapper.readTree(event.getPayload());
                UUID orderId = UUID.fromString(node.get("order_id").asText());
                UUID restaurantId = UUID.fromString(node.get("restaurant_id").asText());
                DispatchMessage message = new DispatchMessage(
                        event.getId(), orderId, restaurantId, event.getAttempts() + 1);

                rabbitTemplate.convertAndSend(
                        RabbitMqConfig.DISPATCH_EXCHANGE,
                        RabbitMqConfig.DISPATCH_ROUTING_KEY,
                        message
                );
                event.markPublished();
                outboxEventRepository.save(event);
                log.debug("Published dispatch outbox event id={} order id={}", event.getId(), orderId);
            } catch (Exception ex) {
                event.recordFailure(maxAttempts);
                outboxEventRepository.save(event);
                log.error("Failed to publish outbox event id={} (attempt {}/{}): {}",
                        event.getId(), event.getAttempts(), maxAttempts, ex.getMessage());
            }
        }
    }
}
