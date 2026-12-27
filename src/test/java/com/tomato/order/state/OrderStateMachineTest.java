package com.tomato.order.state;

import com.tomato.common.exception.ApiException;
import com.tomato.common.exception.ConflictException;
import com.tomato.common.exception.ForbiddenException;
import com.tomato.user.Role;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class OrderStateMachineTest {

    private final OrderStateMachine stateMachine = new OrderStateMachine();

    @Test
    void allowsFullHappyPathLifecycle() {
        assertThatCode(() -> stateMachine.validateTransition(
                OrderStatus.PLACED, OrderStatus.ACCEPTED, PaymentStatus.SUCCEEDED, Role.RESTAURANT))
                .doesNotThrowAnyException();
        assertThatCode(() -> stateMachine.validateTransition(
                OrderStatus.ACCEPTED, OrderStatus.READY, PaymentStatus.SUCCEEDED, Role.RESTAURANT))
                .doesNotThrowAnyException();
        assertThatCode(() -> stateMachine.validateTransition(
                OrderStatus.READY, OrderStatus.PICKED_UP, PaymentStatus.SUCCEEDED, Role.RIDER))
                .doesNotThrowAnyException();
        assertThatCode(() -> stateMachine.validateTransition(
                OrderStatus.PICKED_UP, OrderStatus.DELIVERED, PaymentStatus.SUCCEEDED, Role.RIDER))
                .doesNotThrowAnyException();
    }

    @Test
    void rejectsAcceptingUnpaidOrder() {
        assertThatThrownBy(() -> stateMachine.validateTransition(
                OrderStatus.PLACED, OrderStatus.ACCEPTED, PaymentStatus.PENDING, Role.RESTAURANT))
                .isInstanceOf(ConflictException.class);
    }

    @Test
    void rejectsIllegalTransitionsWith422() {
        assertThatThrownBy(() -> stateMachine.validateTransition(
                OrderStatus.DELIVERED, OrderStatus.READY, PaymentStatus.SUCCEEDED, Role.RESTAURANT))
                .isInstanceOf(ApiException.class)
                .extracting(ex -> ((ApiException) ex).getStatus())
                .isEqualTo(HttpStatus.UNPROCESSABLE_ENTITY);

        assertThatThrownBy(() -> stateMachine.validateTransition(
                OrderStatus.PLACED, OrderStatus.PICKED_UP, PaymentStatus.SUCCEEDED, Role.RIDER))
                .isInstanceOf(ApiException.class)
                .extracting(ex -> ((ApiException) ex).getStatus())
                .isEqualTo(HttpStatus.UNPROCESSABLE_ENTITY);

        assertThatThrownBy(() -> stateMachine.validateTransition(
                OrderStatus.PLACED, OrderStatus.PLACED, PaymentStatus.PENDING, Role.RESTAURANT))
                .isInstanceOf(ApiException.class)
                .extracting(ex -> ((ApiException) ex).getStatus())
                .isEqualTo(HttpStatus.UNPROCESSABLE_ENTITY);
    }

    @Test
    void rejectsUnauthorizedRoleForTransition() {
        assertThatThrownBy(() -> stateMachine.validateTransition(
                OrderStatus.PLACED, OrderStatus.ACCEPTED, PaymentStatus.SUCCEEDED, Role.CUSTOMER))
                .isInstanceOf(ForbiddenException.class);

        assertThatThrownBy(() -> stateMachine.validateTransition(
                OrderStatus.ACCEPTED, OrderStatus.READY, PaymentStatus.SUCCEEDED, Role.RIDER))
                .isInstanceOf(ForbiddenException.class);

        assertThatThrownBy(() -> stateMachine.validateTransition(
                OrderStatus.READY, OrderStatus.PICKED_UP, PaymentStatus.SUCCEEDED, Role.RESTAURANT))
                .isInstanceOf(ForbiddenException.class);
    }

    @Test
    void enforcesCancellationRulesByRoleAndState() {
        // Allowed cancellations
        assertThatCode(() -> stateMachine.validateTransition(
                OrderStatus.PLACED, OrderStatus.CANCELLED, PaymentStatus.PENDING, Role.CUSTOMER))
                .doesNotThrowAnyException();
        assertThatCode(() -> stateMachine.validateTransition(
                OrderStatus.ACCEPTED, OrderStatus.CANCELLED, PaymentStatus.SUCCEEDED, Role.RESTAURANT))
                .doesNotThrowAnyException();
        assertThatCode(() -> stateMachine.validateTransition(
                OrderStatus.READY, OrderStatus.CANCELLED, PaymentStatus.SUCCEEDED, Role.ADMIN))
                .doesNotThrowAnyException();

        // Forbidden cancellations
        assertThatThrownBy(() -> stateMachine.validateTransition(
                OrderStatus.ACCEPTED, OrderStatus.CANCELLED, PaymentStatus.SUCCEEDED, Role.CUSTOMER))
                .isInstanceOf(ForbiddenException.class);
        assertThatThrownBy(() -> stateMachine.validateTransition(
                OrderStatus.READY, OrderStatus.CANCELLED, PaymentStatus.SUCCEEDED, Role.RESTAURANT))
                .isInstanceOf(ForbiddenException.class);
        assertThatThrownBy(() -> stateMachine.validateTransition(
                OrderStatus.PLACED, OrderStatus.CANCELLED, PaymentStatus.PENDING, Role.RIDER))
                .isInstanceOf(ForbiddenException.class);

        // Terminal/picked-up cannot be cancelled even by admin
        assertThatThrownBy(() -> stateMachine.validateTransition(
                OrderStatus.PICKED_UP, OrderStatus.CANCELLED, PaymentStatus.SUCCEEDED, Role.ADMIN))
                .isInstanceOf(ApiException.class)
                .satisfies(ex -> assertThat(((ApiException) ex).getStatus())
                        .isEqualTo(HttpStatus.UNPROCESSABLE_ENTITY));
        assertThatThrownBy(() -> stateMachine.validateTransition(
                OrderStatus.DELIVERED, OrderStatus.CANCELLED, PaymentStatus.SUCCEEDED, Role.ADMIN))
                .isInstanceOf(ApiException.class)
                .satisfies(ex -> assertThat(((ApiException) ex).getStatus())
                        .isEqualTo(HttpStatus.UNPROCESSABLE_ENTITY));
    }
}
