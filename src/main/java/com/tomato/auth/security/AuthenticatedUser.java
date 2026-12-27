package com.tomato.auth.security;

import com.tomato.user.Role;

import java.util.UUID;

public record AuthenticatedUser(
        UUID id,
        String email,
        Role role
) {
}
