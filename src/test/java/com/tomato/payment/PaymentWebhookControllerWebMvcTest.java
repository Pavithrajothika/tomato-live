package com.tomato.payment;

import com.tomato.auth.security.JwtAuthenticationFilter;
import com.tomato.auth.security.JwtService;
import com.tomato.auth.security.RestAccessDeniedHandler;
import com.tomato.auth.security.RestAuthenticationEntryPoint;
import com.tomato.config.AppProperties;
import com.tomato.config.SecurityConfig;
import com.tomato.order.state.PaymentStatus;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import java.time.Instant;
import java.util.UUID;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(controllers = PaymentWebhookController.class)
@Import({
        SecurityConfig.class,
        JwtService.class,
        JwtAuthenticationFilter.class,
        RestAuthenticationEntryPoint.class,
        RestAccessDeniedHandler.class,
        WebhookSignatureVerifier.class,
        PaymentWebhookControllerWebMvcTest.PropertiesConfig.class
})
@ActiveProfiles("test")
class PaymentWebhookControllerWebMvcTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private WebhookSignatureVerifier signatureVerifier;

    @MockitoBean
    private PaymentWebhookService webhookService;

    @Test
    void validSignatureProcessesWebhookWithoutJwt() throws Exception {
        UUID orderId = UUID.randomUUID();
        String rawBody = """
                {
                  "id": "pay_test_001",
                  "type": "payment.succeeded",
                  "data": {
                    "order_id": "%s",
                    "amount": 200
                  }
                }
                """.formatted(orderId);
        String signature = signatureVerifier.sign(Instant.now().getEpochSecond(), rawBody);

        when(webhookService.handleWebhook(any(), eq(rawBody)))
                .thenReturn(new PaymentWebhookResponse(
                        true, false, "pay_test_001", orderId, PaymentStatus.SUCCEEDED, "Payment event processed"));

        mockMvc.perform(post("/api/payments/webhook")
                        .contentType(MediaType.APPLICATION_JSON)
                        .header("X-Signature", signature)
                        .content(rawBody))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.received").value(true))
                .andExpect(jsonPath("$.duplicate").value(false))
                .andExpect(jsonPath("$.event_id").value("pay_test_001"))
                .andExpect(jsonPath("$.order_id").value(orderId.toString()))
                .andExpect(jsonPath("$.payment_status").value("SUCCEEDED"));
    }

    @Test
    void invalidSignatureReturns401Json() throws Exception {
        String rawBody = """
                {"id":"pay_test_001","type":"payment.succeeded","data":{"order_id":"%s","amount":200}}"""
                .formatted(UUID.randomUUID());
        String badSignature = "t=" + Instant.now().getEpochSecond() + ",v1=" + "f".repeat(64);

        mockMvc.perform(post("/api/payments/webhook")
                        .contentType(MediaType.APPLICATION_JSON)
                        .header("X-Signature", badSignature)
                        .content(rawBody))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.status").value(401))
                .andExpect(jsonPath("$.error").value("UNAUTHORIZED"))
                .andExpect(jsonPath("$.path").value("/api/payments/webhook"));
    }

    @Test
    void missingSignatureReturns401Json() throws Exception {
        mockMvc.perform(post("/api/payments/webhook")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{}"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.status").value(401));
    }

    @Test
    void duplicateWebhookReturns200WithDuplicateFlag() throws Exception {
        UUID orderId = UUID.randomUUID();
        String rawBody = """
                {"id":"pay_test_001","type":"payment.succeeded","data":{"order_id":"%s","amount":200}}"""
                .formatted(orderId);
        String signature = signatureVerifier.sign(Instant.now().getEpochSecond(), rawBody);

        when(webhookService.handleWebhook(any(), eq(rawBody)))
                .thenReturn(new PaymentWebhookResponse(
                        true, true, "pay_test_001", orderId, PaymentStatus.SUCCEEDED, "Duplicate webhook event ignored"));

        mockMvc.perform(post("/api/payments/webhook")
                        .contentType(MediaType.APPLICATION_JSON)
                        .header("X-Signature", signature)
                        .content(rawBody))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.received").value(true))
                .andExpect(jsonPath("$.duplicate").value(true));
    }

    @Test
    void staleTimestampReturns401Json() throws Exception {
        String rawBody = """
                {"id":"pay_test_001","type":"payment.succeeded","data":{"order_id":"%s","amount":200}}"""
                .formatted(UUID.randomUUID());
        String staleSignature = signatureVerifier.sign(Instant.now().getEpochSecond() - 600, rawBody);

        mockMvc.perform(post("/api/payments/webhook")
                        .contentType(MediaType.APPLICATION_JSON)
                        .header("X-Signature", staleSignature)
                        .content(rawBody))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.status").value(401));
    }

    @Test
    void malformedJsonWithValidSignatureReturns400() throws Exception {
        String badJson = "{not-valid-json";
        String signature = signatureVerifier.sign(Instant.now().getEpochSecond(), badJson);

        mockMvc.perform(post("/api/payments/webhook")
                        .contentType(MediaType.APPLICATION_JSON)
                        .header("X-Signature", signature)
                        .content(badJson))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.status").value(400));
    }

    @EnableConfigurationProperties(AppProperties.class)
    static class PropertiesConfig {
    }
}
