package com.tomato.order.controller;

import com.tomato.auth.security.AuthenticatedUser;
import com.tomato.auth.security.CurrentUserProvider;
import com.tomato.common.response.ApiErrorResponse;
import com.tomato.order.dto.CreateOrderRequest;
import com.tomato.order.dto.OrderResponse;
import com.tomato.order.dto.UpdateOrderStatusRequest;
import com.tomato.order.service.OrderCreationResult;
import com.tomato.order.service.OrderService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.enums.ParameterIn;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.responses.ApiResponses;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.UUID;

@RestController
@RequestMapping("/api/orders")
@Tag(name = "Orders", description = "Idempotent order creation, retrieval, and lifecycle state transitions")
public class OrderController {

    public static final String IDEMPOTENCY_KEY_HEADER = "Idempotency-Key";

    private final OrderService orderService;
    private final CurrentUserProvider currentUserProvider;

    public OrderController(OrderService orderService, CurrentUserProvider currentUserProvider) {
        this.orderService = orderService;
        this.currentUserProvider = currentUserProvider;
    }

    @PostMapping
    @PreAuthorize("hasRole('CUSTOMER')")
    @Operation(
            summary = "Create a new order (idempotent)",
            description = "Requires an Idempotency-Key header. Repeating the same key with the same payload "
                    + "returns the original order; reusing the key with a different payload returns 409 Conflict."
    )
    @ApiResponses({
            @ApiResponse(responseCode = "201", description = "Order created (or original response replayed)"),
            @ApiResponse(responseCode = "400", description = "Invalid payload or missing Idempotency-Key header",
                    content = @Content(schema = @Schema(implementation = ApiErrorResponse.class))),
            @ApiResponse(responseCode = "401", description = "Unauthorized",
                    content = @Content(schema = @Schema(implementation = ApiErrorResponse.class))),
            @ApiResponse(responseCode = "403", description = "Forbidden - CUSTOMER role required",
                    content = @Content(schema = @Schema(implementation = ApiErrorResponse.class))),
            @ApiResponse(responseCode = "404", description = "Restaurant not found",
                    content = @Content(schema = @Schema(implementation = ApiErrorResponse.class))),
            @ApiResponse(responseCode = "409", description = "Idempotency-Key reused with different payload",
                    content = @Content(schema = @Schema(implementation = ApiErrorResponse.class))),
            @ApiResponse(responseCode = "422", description = "Restaurant not accepting orders",
                    content = @Content(schema = @Schema(implementation = ApiErrorResponse.class)))
    })
    public ResponseEntity<OrderResponse> createOrder(
            @Parameter(
                    name = IDEMPOTENCY_KEY_HEADER,
                    in = ParameterIn.HEADER,
                    required = true,
                    description = "Client-generated unique key ensuring safe retries without duplicate orders",
                    example = "ord-key-123e4567"
            )
            @RequestHeader(IDEMPOTENCY_KEY_HEADER) String idempotencyKey,
            @Valid @RequestBody CreateOrderRequest request
    ) {
        AuthenticatedUser currentUser = currentUserProvider.getCurrentUser();
        OrderCreationResult result = orderService.createOrder(currentUser, idempotencyKey, request);
        return ResponseEntity.status(result.httpStatus()).body(result.order());
    }

    @GetMapping("/{id}")
    @Operation(
            summary = "Get an order by ID",
            description = "Accessible to the order's customer, owning restaurant, assigned rider, or an admin."
    )
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "Order details returned"),
            @ApiResponse(responseCode = "401", description = "Unauthorized",
                    content = @Content(schema = @Schema(implementation = ApiErrorResponse.class))),
            @ApiResponse(responseCode = "403", description = "Forbidden - caller does not own or serve this order",
                    content = @Content(schema = @Schema(implementation = ApiErrorResponse.class))),
            @ApiResponse(responseCode = "404", description = "Order not found",
                    content = @Content(schema = @Schema(implementation = ApiErrorResponse.class)))
    })
    public ResponseEntity<OrderResponse> getOrder(@PathVariable UUID id) {
        AuthenticatedUser currentUser = currentUserProvider.getCurrentUser();
        return ResponseEntity.ok(orderService.getOrder(currentUser, id));
    }

    @PostMapping("/{id}/status")
    @Operation(
            summary = "Transition an order's lifecycle status",
            description = "Enforces PLACED -> ACCEPTED -> READY -> PICKED_UP -> DELIVERED plus role-scoped "
                    + "CANCELLED rules. Accepting requires payment_status = SUCCEEDED. Transitioning to READY "
                    + "records a transactional outbox event for asynchronous dispatch."
    )
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "Order status updated"),
            @ApiResponse(responseCode = "400", description = "Invalid request body",
                    content = @Content(schema = @Schema(implementation = ApiErrorResponse.class))),
            @ApiResponse(responseCode = "401", description = "Unauthorized",
                    content = @Content(schema = @Schema(implementation = ApiErrorResponse.class))),
            @ApiResponse(responseCode = "403", description = "Forbidden for caller role or ownership",
                    content = @Content(schema = @Schema(implementation = ApiErrorResponse.class))),
            @ApiResponse(responseCode = "404", description = "Order not found",
                    content = @Content(schema = @Schema(implementation = ApiErrorResponse.class))),
            @ApiResponse(responseCode = "409", description = "Unpaid order cannot be accepted",
                    content = @Content(schema = @Schema(implementation = ApiErrorResponse.class))),
            @ApiResponse(responseCode = "422", description = "Illegal state transition",
                    content = @Content(schema = @Schema(implementation = ApiErrorResponse.class)))
    })
    public ResponseEntity<OrderResponse> updateOrderStatus(
            @PathVariable UUID id,
            @Valid @RequestBody UpdateOrderStatusRequest request
    ) {
        AuthenticatedUser currentUser = currentUserProvider.getCurrentUser();
        return ResponseEntity.ok(orderService.updateOrderStatus(currentUser, id, request));
    }
}
