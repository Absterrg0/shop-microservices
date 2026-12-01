package com.example.shop.auth.client;

import java.util.List;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Internal services allowed to get tokens with the OAuth 2.0 client-credentials grant.
 * Secrets come from the environment, never from source control.
 */
@ConfigurationProperties("app")
public record ServiceClientProperties(List<ServiceClient> serviceClients) {

    public ServiceClientProperties {
        serviceClients = serviceClients == null ? List.of() : List.copyOf(serviceClients);
    }

    public record ServiceClient(String clientId, String clientSecret, List<String> roles) {

        public ServiceClient {
            roles = roles == null ? List.of() : List.copyOf(roles);
        }
    }
}
