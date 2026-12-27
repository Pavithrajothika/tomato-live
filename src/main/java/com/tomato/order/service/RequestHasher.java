package com.tomato.order.service;

import com.tomato.order.dto.CreateOrderRequest;
import com.tomato.order.dto.OrderItemRequest;
import org.springframework.stereotype.Component;

import java.math.RoundingMode;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;

/**
 * Produces a deterministic SHA-256 hash of a canonicalized order creation payload
 * so idempotency checks detect payload mismatches reliably (including numeric scale differences).
 */
@Component
public class RequestHasher {

    public String hashCreateOrderRequest(CreateOrderRequest request) {
        StringBuilder canonical = new StringBuilder();
        canonical.append("restaurant=").append(request.restaurantId()).append(';');
        for (OrderItemRequest item : request.items()) {
            canonical.append("item=")
                    .append(item.itemName().trim())
                    .append("|qty=").append(item.quantity())
                    .append("|price=").append(item.unitPrice().setScale(2, RoundingMode.HALF_UP).toPlainString())
                    .append(';');
        }
        return sha256Hex(canonical.toString());
    }

    private String sha256Hex(String input) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            byte[] hash = digest.digest(input.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(hash);
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException("SHA-256 algorithm unavailable", ex);
        }
    }
}
