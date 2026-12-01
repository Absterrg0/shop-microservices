package com.example.shop.auth.token;

import com.example.shop.auth.user.UserAccount;
import com.example.shop.common.security.AuthenticatedUser;
import com.nimbusds.jose.jwk.RSAKey;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.springframework.security.oauth2.jose.jws.SignatureAlgorithm;
import org.springframework.security.oauth2.jwt.JwsHeader;
import org.springframework.security.oauth2.jwt.JwtClaimsSet;
import org.springframework.security.oauth2.jwt.JwtEncoder;
import org.springframework.security.oauth2.jwt.JwtEncoderParameters;
import org.springframework.stereotype.Service;

@Service
public class TokenService {

    private final JwtEncoder encoder;
    private final JwtProperties properties;
    private final String keyId;
    private final Clock clock;

    public TokenService(JwtEncoder encoder, JwtProperties properties, RSAKey signingKey, Clock clock) {
        this.encoder = encoder;
        this.properties = properties;
        this.keyId = signingKey.getKeyID();
        this.clock = clock;
    }

    public IssuedToken issue(UserAccount user) {
        Instant now = clock.instant();
        Instant expiresAt = now.plus(properties.accessTokenTtl());
        JwtClaimsSet claims = JwtClaimsSet.builder()
                .id(UUID.randomUUID().toString())
                .issuer(properties.issuer())
                .audience(List.of(properties.audience()))
                .subject(user.getUsername())
                .issuedAt(now)
                .expiresAt(expiresAt)
                .claim(AuthenticatedUser.CLAIM_USER_ID, user.getId())
                .claim(AuthenticatedUser.CLAIM_EMAIL, user.getEmail())
                .claim(AuthenticatedUser.CLAIM_ROLES, user.getRoles().stream().sorted().toList())
                .build();
        return sign(claims, expiresAt);
    }

    /** Token for an internal service (client-credentials grant). It carries no user id or email. */
    public IssuedToken issueForClient(String clientId, List<String> roles) {
        Instant now = clock.instant();
        Instant expiresAt = now.plus(properties.accessTokenTtl());
        JwtClaimsSet claims = JwtClaimsSet.builder()
                .id(UUID.randomUUID().toString())
                .issuer(properties.issuer())
                .audience(List.of(properties.audience()))
                .subject(clientId)
                .issuedAt(now)
                .expiresAt(expiresAt)
                .claim("client_id", clientId)
                .claim(AuthenticatedUser.CLAIM_ROLES, roles.stream().sorted().toList())
                .build();
        return sign(claims, expiresAt);
    }

    private IssuedToken sign(JwtClaimsSet claims, Instant expiresAt) {
        JwsHeader header = JwsHeader.with(SignatureAlgorithm.RS256).keyId(keyId).build();
        String token = encoder.encode(JwtEncoderParameters.from(header, claims)).getTokenValue();
        return new IssuedToken(token, properties.accessTokenTtl().toSeconds(), expiresAt);
    }

    public record IssuedToken(String value, long expiresInSeconds, Instant expiresAt) {
    }
}
