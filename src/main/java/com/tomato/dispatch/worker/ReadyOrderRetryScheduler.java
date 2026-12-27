
package com.tomato.dispatch.worker;

import com.tomato.config.RabbitMqConfig;
import com.tomato.dispatch.dto.DispatchMessage;
import com.tomato.dispatch.entity.OfferStatus;
import com.tomato.dispatch.repository.RiderOfferRepository;
import com.tomato.order.entity.Order;
import com.tomato.order.repository.OrderRepository;
import com.tomato.order.state.OrderStatus;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

@Component
public class ReadyOrderRetryScheduler {

    private static final Logger log =
            LoggerFactory.getLogger(ReadyOrderRetryScheduler.class);

    private final OrderRepository orderRepository;
    private final RiderOfferRepository offerRepository;
    private final RabbitTemplate rabbitTemplate;

    public ReadyOrderRetryScheduler(
            OrderRepository orderRepository,
            RiderOfferRepository offerRepository,
            RabbitTemplate rabbitTemplate) {
        this.orderRepository = orderRepository;
        this.offerRepository = offerRepository;
        this.rabbitTemplate = rabbitTemplate;
    }

    @Scheduled(fixedDelayString = "${app.dispatch.ready-order-retry-ms:10000}")
    public void retryUnassignedReadyOrders() {

        List<Order> orders =
                orderRepository.findTop100ByStatusAndAssignedRiderIdIsNullOrderByCreatedAtAsc(
                        OrderStatus.READY
                );

        Instant now = Instant.now();

        for (Order order : orders) {
            boolean hasPendingOffer =
                    offerRepository.existsByOrderIdAndStatusAndExpiresAtAfter(
                            order.getId(), OfferStatus.PENDING, now
                    );

            if (hasPendingOffer) {
                continue;
            }

            try {
                DispatchMessage message = new DispatchMessage(
                        UUID.randomUUID(),
                        order.getId(),
                        order.getRestaurantId(),
                        1
                );

                rabbitTemplate.convertAndSend(
                        RabbitMqConfig.DISPATCH_EXCHANGE,
                        RabbitMqConfig.DISPATCH_ROUTING_KEY,
                        message
                );

                log.info("Queued retry dispatch for READY order id={}",
                        order.getId());

            } catch (Exception ex) {
                log.error("Failed to queue retry for order id={}",
                        order.getId(), ex);
            }
        }
    }
}
