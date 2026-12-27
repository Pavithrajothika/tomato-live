package com.tomato.rider;

import com.fasterxml.jackson.annotation.JsonProperty;

import java.util.UUID;

public record RiderProfileResponse(
        UUID id,
        @JsonProperty("user_id") UUID userId,
        boolean available,
        int capacity,
        @JsonProperty("current_load") int currentLoad,
        boolean online
) {
}
