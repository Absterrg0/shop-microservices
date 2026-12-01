package com.example.shop.auth.token;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.core.io.Resource;

/**
 * @param issuer value of the {@code iss} claim; resource servers check it
 * @param audience value of the {@code aud} claim; resource servers check it
 * @param accessTokenTtl lifetime of an access token
 * @param privateKeyLocation PKCS#8 PEM private key. When unset, a key pair is generated at startup
 *     (fine for one dev instance; set it when running more than one replica)
 * @param publicKeyLocation X.509 PEM public key matching the private key
 */
@ConfigurationProperties("app.jwt")
public record JwtProperties(
        String issuer,
        String audience,
        Duration accessTokenTtl,
        Resource privateKeyLocation,
        Resource publicKeyLocation) {

    public JwtProperties {
        if (issuer == null || issuer.isBlank()) {
            throw new IllegalArgumentException("app.jwt.issuer is required");
        }
        if (audience == null || audience.isBlank()) {
            throw new IllegalArgumentException("app.jwt.audience is required");
        }
        accessTokenTtl = accessTokenTtl == null ? Duration.ofHours(1) : accessTokenTtl;
    }
}
