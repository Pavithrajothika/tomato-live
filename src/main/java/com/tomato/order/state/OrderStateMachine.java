package com.tomato.order.state;

import com.tomato.common.exception.ApiException;
import com.tomato.common.exception.ConflictException;
import com.tomato.common.exception.ForbiddenException;
import com.tomato.user.Role;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;

import java.util.EnumMap;
import java.util.EnumSet;
import java.util.Map;
import java.util.Set;

/**
 * Enforces legal order lifecycle transitions, payment preconditions, cancellation rules,
 * and role permissions for every state change.
 */
@Component
public class OrderStateMachine {

    private static final Map<OrderStatus, Set<OrderStatus>> ALLOWED_TRANSITIONS;

    static {
        Map<OrderStatus, Set<OrderStatus>> map = new EnumMap<>(OrderStatus.class);
        map.put(OrderStatus.PLACED, EnumSet.of(OrderStatus.ACCEPTED, OrderStatus.CANCELLED));
        map.put(OrderStatus.ACCEPTED, EnumSet.of(OrderStatus.READY, OrderStatus.CANCELLED));
        map.put(OrderStatus.READY, EnumSet.of(OrderStatus.PICKED_UP, OrderStatus.CANCELLED));
        map.put(OrderStatus.PICKED_UP, EnumSet.of(OrderStatus.DELIVERED));
        map.put(OrderStatus.DELIVERED, EnumSet.noneOf(OrderStatus.class));
        map.put(OrderStatus.CANCELLED, EnumSet.noneOf(OrderStatus.class));
        ALLOWED_TRANSITIONS = Map.copyOf(map);
    }

    public void validateTransition(OrderStatus currentStatus,
                                   OrderStatus targetStatus,
                                   PaymentStatus paymentStatus,
                                   Role actorRole) {
        if (currentStatus == targetStatus) {
            throw new ApiException(
                    HttpStatus.UNPROCESSABLE_ENTITY,
                    "Order is already in status " + currentStatus
            );
        }

        Set<OrderStatus> allowedTargets = ALLOWED_TRANSITIONS.getOrDefault(currentStatus, Set.of());
        if (!allowedTargets.contains(targetStatus)) {
            throw new ApiException(
                    HttpStatus.UNPROCESSABLE_ENTITY,
                    "Invalid order state transition: " + currentStatus + " -> " + targetStatus
            );
        }

        validateRolePermission(currentStatus, targetStatus, actorRole);

        if (targetStatus == OrderStatus.ACCEPTED && paymentStatus != PaymentStatus.SUCCEEDED) {
            throw new ConflictException(
                    "Order cannot be accepted before payment succeeds (current payment status: " + paymentStatus + ")"
            );
        }
    }

    private void validateRolePermission(OrderStatus currentStatus, OrderStatus targetStatus, Role actorRole) {
        switch (targetStatus) {
            case ACCEPTED, READY -> {
                if (actorRole != Role.RESTAURANT && actorRole != Role.ADMIN) {
                    throw new ForbiddenException(
                            "Role " + actorRole + " is not allowed to transition order to " + targetStatus
                    );
                }
            }
            case PICKED_UP, DELIVERED -> {
                if (actorRole != Role.RIDER && actorRole != Role.ADMIN) {
                    throw new ForbiddenException(
                            "Role " + actorRole + " is not allowed to transition order to " + targetStatus
                    );
                }
            }
            case CANCELLED -> validateCancellationPermission(currentStatus, actorRole);
            case PLACED -> throw new ApiException(
                    HttpStatus.UNPROCESSABLE_ENTITY,
                    "Orders cannot transition back to PLACED"
            );
        }
    }

    private void validateCancellationPermission(OrderStatus currentStatus, Role actorRole) {
        boolean allowed = switch (actorRole) {
            case CUSTOMER -> currentStatus == OrderStatus.PLACED;
            case RESTAURANT -> currentStatus == OrderStatus.PLACED || currentStatus == OrderStatus.ACCEPTED;
            case ADMIN -> currentStatus == OrderStatus.PLACED
                    || currentStatus == OrderStatus.ACCEPTED
                    || currentStatus == OrderStatus.READY;
            case RIDER -> false;
        };

        if (!allowed) {
            throw new ForbiddenException(
                    "Role " + actorRole + " is not allowed to cancel an order in status " + currentStatus
            );
        }
    }
}
