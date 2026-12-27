package com.tomato.common.exception;

import com.tomato.common.response.ApiErrorResponse;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.mock.web.MockHttpServletRequest;

import static org.assertj.core.api.Assertions.assertThat;

class GlobalExceptionHandlerTest {

    private final GlobalExceptionHandler handler = new GlobalExceptionHandler();

    @Test
    void illegalArgumentReturnsConsistentBadRequestPayload() {
        MockHttpServletRequest request = new MockHttpServletRequest("POST", "/api/orders");

        ResponseEntity<ApiErrorResponse> response = handler.handleIllegalArgument(
                new IllegalArgumentException("Invalid order request"), request);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(response.getBody()).isNotNull();
        assertThat(response.getBody().status()).isEqualTo(400);
        assertThat(response.getBody().error()).isEqualTo("BAD_REQUEST");
        assertThat(response.getBody().message()).isEqualTo("Invalid order request");
        assertThat(response.getBody().path()).isEqualTo("/api/orders");
        assertThat(response.getBody().timestamp()).isNotNull();
    }

    @Test
    void unexpectedExceptionHidesInternalDetails() {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/orders/123");

        ResponseEntity<ApiErrorResponse> response = handler.handleUnexpected(
                new RuntimeException("secret db password leaked"), request);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.INTERNAL_SERVER_ERROR);
        assertThat(response.getBody()).isNotNull();
        assertThat(response.getBody().status()).isEqualTo(500);
        assertThat(response.getBody().error()).isEqualTo("INTERNAL_SERVER_ERROR");
        assertThat(response.getBody().message()).isEqualTo("An unexpected error occurred");
        assertThat(response.getBody().path()).isEqualTo("/api/orders/123");
    }
}
