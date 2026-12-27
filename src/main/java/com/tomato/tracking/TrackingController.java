
package com.tomato.tracking;

import com.tomato.auth.security.AuthenticatedUser;
import com.tomato.order.service.OrderService;
import org.springframework.http.MediaType;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.util.UUID;

@RestController
@RequestMapping("/api/orders")
public class TrackingController {

    private final TrackingService trackingService;
    private final OrderService orderService;

    public TrackingController(
            TrackingService trackingService,
            OrderService orderService) {
        this.trackingService = trackingService;
        this.orderService = orderService;
    }

    @GetMapping(
            value = "/{id}/track",
            produces = MediaType.TEXT_EVENT_STREAM_VALUE
    )
    public SseEmitter trackOrder(
            @PathVariable UUID id,
            @AuthenticationPrincipal AuthenticatedUser actor) {

        orderService.getOrder(actor, id);

        return trackingService.subscribe(id);
    }
}
