package com.tomato.dispatch.worker;

import com.rabbitmq.client.Channel;
import com.tomato.config.AppProperties;
import com.tomato.config.RabbitMqConfig;
import com.tomato.dispatch.dto.DispatchMessage;
import com.tomato.dispatch.service.DispatchService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.core.MessageProperties;
import org.springframework.amqp.rabbit.core.RabbitTemplate;

import java.util.UUID;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.verify;

@ExtendWith(MockitoExtension.class)
class DispatchWorkerTest {

    @Mock private DispatchService dispatchService;
    @Mock private RabbitTemplate rabbitTemplate;
    @Mock private Channel channel;

    private DispatchWorker worker;

    @BeforeEach
    void setUp() {
        AppProperties properties = new AppProperties(
                new AppProperties.JwtProperties("jwt-secret-must-be-at-least-32-characters-long", 3600, "tomato-live"),
                new AppProperties.PaymentProperties("whsec_test", 300),
                new AppProperties.DispatchProperties(5.0, 30, 60, 3),
                null, null, null
        );
        worker = new DispatchWorker(dispatchService, rabbitTemplate, properties);
    }

    @Test
    void acknowledgesMessageOnSuccess() throws Exception {
        UUID orderId = UUID.randomUUID();
        DispatchMessage msg = new DispatchMessage(UUID.randomUUID(), orderId, UUID.randomUUID(), 1);
        Message raw = rawMessage(42L);

        worker.onDispatchMessage(msg, raw, channel);

        verify(dispatchService).dispatchOrder(orderId);
        verify(channel).basicAck(42L, false);
    }

    @Test
    void routesTransientFailureToRetryQueue() throws Exception {
        UUID orderId = UUID.randomUUID();
        DispatchMessage msg = new DispatchMessage(UUID.randomUUID(), orderId, UUID.randomUUID(), 1);
        Message raw = rawMessage(9L);
        doThrow(new RuntimeException("redis timeout")).when(dispatchService).dispatchOrder(orderId);

        worker.onDispatchMessage(msg, raw, channel);

        verify(rabbitTemplate).convertAndSend(
                eq(RabbitMqConfig.DISPATCH_DLX),
                eq(RabbitMqConfig.DISPATCH_RETRY_ROUTING_KEY),
                any(DispatchMessage.class)
        );
        verify(channel).basicAck(9L, false);
    }

    @Test
    void sendsToDlqAfterMaxAttempts() throws Exception {
        UUID orderId = UUID.randomUUID();
        DispatchMessage msg = new DispatchMessage(UUID.randomUUID(), orderId, UUID.randomUUID(), 3);
        Message raw = rawMessage(7L);
        doThrow(new RuntimeException("permanent failure")).when(dispatchService).dispatchOrder(orderId);

        worker.onDispatchMessage(msg, raw, channel);

        verify(channel).basicNack(7L, false, false);
    }

    private Message rawMessage(long deliveryTag) {
        MessageProperties props = new MessageProperties();
        props.setDeliveryTag(deliveryTag);
        return new Message(new byte[0], props);
    }
}
