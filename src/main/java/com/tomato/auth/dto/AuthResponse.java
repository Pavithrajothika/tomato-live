package com.tomato.auth.dto;

import com.fasterxml.jackson.annotation.JsonProperty;
import com.tomato.user.UserResponse;

public record AuthResponse(
        @JsonProperty("access_token") String accessToken,
        @JsonProperty("token_type") String tokenType,
        @JsonProperty("expires_in") long expiresIn,
        UserResponse user
) {
    public static AuthResponse bearer(String token, long expiresIn, UserResponse user) {
        return new AuthResponse(token, "Bearer", expiresIn, user);
    }
}
