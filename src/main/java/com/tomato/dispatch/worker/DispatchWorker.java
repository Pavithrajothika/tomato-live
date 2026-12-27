package com.tomato.dispatch.worker;

import com.rabbitmq.client.Channel;
import com.tomato.config.AppProperties;
import com.tomato.config.RabbitMqConfig;
import com.tomato.dispatch.dto.DispatchMessage;
import com.tomato.dispatch.service.DispatchService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.rabbit.annotation.RabbitListener;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.stereotype.Component;

import java.io.IOException;

/**
 * RabbitMQ consumer that executes rider lookup and offer creation asynchronously,
 * outside the HTTP request thread, with manual ACK, retry queue, and DLQ handling.
 */
@Component
public class DispatchWorker {

    private static final Logger log = LoggerFactory.getLogger(DispatchWorker.class);

    private final DispatchService dispatchService;
    private final RabbitTemplate rabbitTemplate;
    private final int maxAttempts;

    public DispatchWorker(DispatchService dispatchService,
                          RabbitTemplate rabbitTemplate,
                          AppProperties properties) {
        this.dispatchService = dispatchService;
        this.rabbitTemplate = rabbitTemplate;
        this.maxAttempts = properties.dispatch().maxAttempts();
    }

    @RabbitListener(queues = RabbitMqConfig.DISPATCH_QUEUE)
    public void onDispatchMessage(DispatchMessage dispatchMessage,
                                  Message rawMessage,
                                  Channel channel) throws IOException {
        long deliveryTag = rawMessage.getMessageProperties().getDeliveryTag();
        try {
            dispatchService.dispatchOrder(dispatchMessage.orderId());
            channel.basicAck(deliveryTag, false);
        } catch (Exception ex) {
            log.error("Dispatch processing failed for order id={} attempt={}/{}: {}",
                    dispatchMessage.orderId(), dispatchMessage.attempt(), maxAttempts, ex.getMessage(), ex);
            if (dispatchMessage.attempt() < maxAttempts) {
                DispatchMessage retry = new DispatchMessage(
                        dispatchMessage.eventId(),
                        dispatchMessage.orderId(),
                        dispatchMessage.restaurantId(),
                        dispatchMessage.attempt() + 1
                );
                rabbitTemplate.convertAndSend(
                        RabbitMqConfig.DISPATCH_DLX,
                        RabbitMqConfig.DISPATCH_RETRY_ROUTING_KEY,
                        retry
                );
                channel.basicAck(deliveryTag, false);
            } else {
                // Route permanently failed jobs to the dead-letter queue without requeuing indefinitely.
                channel.basicNack(deliveryTag, false, false);
            }
        }
    }
}
