package com.example.shop.ops;

import java.util.List;

import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties("ops")
public record OpsProperties(
        String namespace,
        String probeNamespace,
        String apiServer,
        String discoveryUrl,
        String orderServiceUrl,
        List<String> scalableDeployments,
        int maxReplicas) {
}
