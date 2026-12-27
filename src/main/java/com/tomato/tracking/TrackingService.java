package com.tomato.tracking;

import org.springframework.stereotype.Service;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.io.IOException;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;


@Service
public class TrackingService {

    private final Map<UUID, CopyOnWriteArrayList<SseEmitter>> connections =
            new ConcurrentHashMap<>();

    public SseEmitter subscribe(UUID orderId) {

        SseEmitter emitter = new SseEmitter(30 * 60 * 1000L);

        connections.computeIfAbsent(
                orderId, id -> new CopyOnWriteArrayList<>()
        ).add(emitter);

        emitter.onCompletion(() -> remove(orderId, emitter));
        emitter.onTimeout(() -> remove(orderId, emitter));
        emitter.onError(error -> remove(orderId, emitter));

        try {
            emitter.send(SseEmitter.event()
                    .name("connected")
                    .data("Tracking connected for order: " + orderId));
        } catch (IOException e) {
            remove(orderId, emitter);
            emitter.completeWithError(e);
        }

        return emitter;
    }

    public void publishLocation(UUID orderId, Object location) {

        var emitters = connections.get(orderId);

        if (emitters == null) {
            return;
        }

        for (SseEmitter emitter : emitters) {
            try {
                emitter.send(SseEmitter.event()
                        .name("location")
                        .data(location));
            } catch (IOException e) {
                remove(orderId, emitter);
            }
        }
    }

    private void remove(UUID orderId, SseEmitter emitter) {

        var emitters = connections.get(orderId);

        if (emitters != null) {
            emitters.remove(emitter);

            if (emitters.isEmpty()) {
                connections.remove(orderId, emitters);
            }
        }
    }
}