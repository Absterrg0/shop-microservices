package com.example.shop.common.security;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.security.oauth2.jwt.Jwt;

class AuthenticatedUserTest {

    @Test
    void readsUserClaimsFromToken() {
        Jwt jwt = Jwt.withTokenValue("t")
                .header("alg", "RS256")
                .subject("alice")
                .claim("uid", 42L)
                .claim("email", "alice@example.com")
                .claim("roles", List.of("USER", "ADMIN"))
                .issuedAt(Instant.now())
                .expiresAt(Instant.now().plusSeconds(60))
                .build();

        AuthenticatedUser user = AuthenticatedUser.from(jwt);

        assertThat(user.id()).isEqualTo(42L);
        assertThat(user.username()).isEqualTo("alice");
        assertThat(user.email()).isEqualTo("alice@example.com");
        assertThat(user.isAdmin()).isTrue();
    }

    @Test
    void serviceTokenHasNoUserId() {
        Jwt jwt = Jwt.withTokenValue("t")
                .header("alg", "RS256")
                .subject("order-service")
                .claim("roles", List.of("SERVICE"))
                .build();

        AuthenticatedUser user = AuthenticatedUser.from(jwt);

        assertThat(user.id()).isNull();
        assertThat(user.isAdmin()).isFalse();
        assertThat(user.roles()).containsExactly("SERVICE");
    }
}
