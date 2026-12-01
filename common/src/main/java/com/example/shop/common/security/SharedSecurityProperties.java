package com.example.shop.common.security;

import java.util.List;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Paths a service serves without a token.
 *
 * @param publicPaths paths open for every HTTP method
 * @param publicGetPaths paths open for GET requests only
 */
@ConfigurationProperties("app.security")
public record SharedSecurityProperties(List<String> publicPaths, List<String> publicGetPaths) {

    public SharedSecurityProperties {
        publicPaths = publicPaths == null ? List.of() : List.copyOf(publicPaths);
        publicGetPaths = publicGetPaths == null ? List.of() : List.copyOf(publicGetPaths);
    }
}
