package com.example.shop.gateway;

import java.net.InetSocketAddress;
import java.security.Principal;
import org.springframework.cloud.gateway.filter.ratelimit.KeyResolver;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import reactor.core.publisher.Mono;

@Configuration(proxyBeanMethods = false)
public class RateLimitConfig {

    /**
     * Rate-limits authenticated calls per user and anonymous calls (login, register) per client IP.
     * The IP comes from the TCP connection, not from X-Forwarded-For, because a client can forge
     * that header. Behind an ingress, configure the ingress to rate-limit by real client IP.
     */
    @Bean
    KeyResolver userOrIpKeyResolver() {
        return exchange -> exchange.getPrincipal()
                .map(Principal::getName)
                .map(name -> "user:" + name)
                .switchIfEmpty(Mono.fromSupplier(() -> "ip:" + clientIp(exchange.getRequest().getRemoteAddress())));
    }

    static String clientIp(InetSocketAddress remoteAddress) {
        if (remoteAddress == null) {
            return "unknown";
        }
        return remoteAddress.getAddress() != null ? remoteAddress.getAddress().getHostAddress()
                : remoteAddress.getHostString();
    }
}
