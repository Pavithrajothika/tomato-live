package com.tomato.rider;

import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;

import java.util.UUID;

public record RiderCreateRequest(
        @NotNull UUID userId,
        @Min(1) int capacity
) {
}