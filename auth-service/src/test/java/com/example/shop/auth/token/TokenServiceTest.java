package com.example.shop.auth.token;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.example.shop.auth.user.UserAccount;
import com.nimbusds.jose.jwk.RSAKey;
import java.lang.reflect.Field;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.JwtValidationException;

class TokenServiceTest {

    private final JwtKeyConfig config = new JwtKeyConfig();
    private final JwtProperties properties = new JwtProperties("http://auth-service", "shop-api",
            Duration.ofMinutes(30), null, null);
    private RSAKey key;
    private TokenService tokenService;
    private JwtDecoder decoder;

    @BeforeEach
    void setUp() throws Exception {
        key = config.signingKey(properties);
        tokenService = new TokenService(config.jwtEncoder(key), properties, key, Clock.systemUTC());
        decoder = config.jwtDecoder(key, properties);
    }

    @Test
    void issuedUserTokenVerifiesAndCarriesClaims() throws Exception {
        UserAccount user = new UserAccount("alice", "alice@example.com", "hash", Set.of("USER"));
        setId(user, 7L);

        TokenService.IssuedToken token = tokenService.issue(user);
        Jwt jwt = decoder.decode(token.value());

        assertThat(jwt.getSubject()).isEqualTo("alice");
        assertThat(jwt.getAudience()).containsExactly("shop-api");
        assertThat(jwt.getClaimAsString("iss")).isEqualTo("http://auth-service");
        assertThat(((Number) jwt.getClaim("uid")).longValue()).isEqualTo(7L);
        assertThat(jwt.getClaimAsStringList("roles")).containsExactly("USER");
        assertThat(jwt.getHeaders()).containsEntry("kid", key.getKeyID());
        assertThat(token.expiresInSeconds()).isEqualTo(1800);
    }

    @Test
    void serviceTokenHasRolesButNoUserId() {
        Jwt jwt = decoder.decode(tokenService.issueForClient("order-service", List.of("SERVICE")).value());

        assertThat(jwt.getSubject()).isEqualTo("order-service");
        assertThat(jwt.hasClaim("uid")).isFalse();
        assertThat(jwt.getClaimAsStringList("roles")).containsExactly("SERVICE");
    }

    @Test
    void rejectsTokenForAnotherAudience() throws Exception {
        JwtProperties other = new JwtProperties("http://auth-service", "another-api", Duration.ofMinutes(5), null, null);
        TokenService otherIssuer = new TokenService(config.jwtEncoder(key), other, key, Clock.systemUTC());
        String token = otherIssuer.issueForClient("x", List.of()).value();

        assertThatThrownBy(() -> decoder.decode(token)).isInstanceOf(JwtValidationException.class);
    }

    @Test
    void rejectsExpiredToken() {
        Clock past = Clock.fixed(Instant.now().minus(Duration.ofHours(2)), ZoneOffset.UTC);
        TokenService stale = new TokenService(config.jwtEncoder(key), properties, key, past);
        String token = stale.issueForClient("x", List.of()).value();

        assertThatThrownBy(() -> decoder.decode(token)).isInstanceOf(JwtValidationException.class);
    }

    private static void setId(UserAccount user, Long id) throws Exception {
        Field field = UserAccount.class.getDeclaredField("id");
        field.setAccessible(true);
        field.set(user, id);
    }
}
