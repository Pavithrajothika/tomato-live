package com.tomato.payment;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.tomato.common.response.ApiErrorResponse;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.enums.ParameterIn;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.ExampleObject;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.responses.ApiResponses;
import io.swagger.v3.oas.annotations.security.SecurityRequirements;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.ConstraintViolation;
import jakarta.validation.Validator;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.Set;
import java.util.stream.Collectors;

@RestController
@RequestMapping("/api/payments")
@Tag(name = "Payments", description = "Signed payment webhook ingestion with replay protection")
public class PaymentWebhookController {

    public static final String SIGNATURE_HEADER = "X-Signature";

    private final WebhookSignatureVerifier signatureVerifier;
    private final PaymentWebhookService webhookService;
    private final ObjectMapper objectMapper;
    private final Validator validator;

    public PaymentWebhookController(WebhookSignatureVerifier signatureVerifier,
                                    PaymentWebhookService webhookService,
                                    ObjectMapper objectMapper,
                                    Validator validator) {
        this.signatureVerifier = signatureVerifier;
        this.webhookService = webhookService;
        this.objectMapper = objectMapper;
        this.validator = validator;
    }

    @PostMapping(value = "/webhook", consumes = MediaType.APPLICATION_JSON_VALUE)
    @SecurityRequirements
    @Operation(
            summary = "Receive signed payment webhook events",
            description = "Verifies X-Signature formatted as "
                    + "`t=<unix_seconds>,v1=<hex HMAC-SHA256(secret, \"<t>.<raw_request_body>\")>` "
                    + "using constant-time comparison and timestamp tolerance. "
                    + "Repeated event IDs are handled idempotently and never update the payment twice."
    )
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "Webhook processed or duplicate safely ignored"),
            @ApiResponse(responseCode = "400", description = "Malformed JSON or invalid webhook payload",
                    content = @Content(schema = @Schema(implementation = ApiErrorResponse.class))),
            @ApiResponse(responseCode = "401", description = "Missing, invalid, or stale X-Signature header",
                    content = @Content(schema = @Schema(implementation = ApiErrorResponse.class))),
            @ApiResponse(responseCode = "404", description = "Referenced order not found",
                    content = @Content(schema = @Schema(implementation = ApiErrorResponse.class))),
            @ApiResponse(responseCode = "409", description = "Conflicting payment state for order",
                    content = @Content(schema = @Schema(implementation = ApiErrorResponse.class))),
            @ApiResponse(responseCode = "422", description = "Unsupported event type or payment amount mismatch",
                    content = @Content(schema = @Schema(implementation = ApiErrorResponse.class)))
    })
    public ResponseEntity<PaymentWebhookResponse> receiveWebhook(
            @Parameter(
                    name = SIGNATURE_HEADER,
                    in = ParameterIn.HEADER,
                    required = true,
                    description = "HMAC-SHA256 signature header: t=<unix_seconds>,v1=<hex>",
                    example = "t=1766742000,v1=0123456789abcdef..."
            )
            @RequestHeader(value = SIGNATURE_HEADER, required = false) String signatureHeader,
            @io.swagger.v3.oas.annotations.parameters.RequestBody(
                    required = true,
                    content = @Content(
                            mediaType = MediaType.APPLICATION_JSON_VALUE,
                            schema = @Schema(implementation = PaymentWebhookPayload.class),
                            examples = @ExampleObject(
                                    value = """
                                            {
                                              "id": "pay_test_001",
                                              "type": "payment.succeeded",
                                              "data": {
                                                "order_id": "11111111-1111-1111-1111-111111111111",
                                                "amount": 200
                                              }
                                            }
                                            """
                            )
                    )
            )
            @RequestBody String rawBody
    ) {
        // Verify signature against exact raw bytes before JSON parsing.
        signatureVerifier.verify(rawBody, signatureHeader);

        PaymentWebhookPayload payload = parseAndValidate(rawBody);
        PaymentWebhookResponse response = webhookService.handleWebhook(payload, rawBody);
        return ResponseEntity.ok(response);
    }

    private PaymentWebhookPayload parseAndValidate(String rawBody) {
        PaymentWebhookPayload payload;
        try {
            payload = objectMapper.readValue(rawBody, PaymentWebhookPayload.class);
        } catch (JsonProcessingException ex) {
            throw new IllegalArgumentException("Malformed webhook JSON payload");
        }

        Set<ConstraintViolation<PaymentWebhookPayload>> violations = validator.validate(payload);
        if (!violations.isEmpty()) {
            String message = violations.stream()
                    .map(ConstraintViolation::getMessage)
                    .sorted()
                    .collect(Collectors.joining("; "));
            throw new IllegalArgumentException(message);
        }
        return payload;
    }
}
