package com.example.shop.order.client;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.authentication.AnonymousAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.authority.AuthorityUtils;
import org.springframework.security.oauth2.client.AuthorizedClientServiceOAuth2AuthorizedClientManager;
import org.springframework.security.oauth2.client.OAuth2AuthorizedClientManager;
import org.springframework.security.oauth2.client.OAuth2AuthorizedClientProviderBuilder;
import org.springframework.security.oauth2.client.OAuth2AuthorizedClientService;
import org.springframework.security.oauth2.client.registration.ClientRegistrationRepository;
import org.springframework.security.oauth2.client.web.client.OAuth2ClientHttpRequestInterceptor;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.support.RestClientHttpServiceGroupConfigurer;
import org.springframework.web.service.registry.HttpServiceGroupConfigurer;
import org.springframework.web.service.registry.ImportHttpServices;

/**
 * HTTP service clients for the services order-service depends on.
 *
 * <ul>
 *   <li>Each group is named after a Eureka service id. Spring Cloud LoadBalancer resolves
 *       {@code http://product-service} to a live instance on every call.</li>
 *   <li>Every request carries order-service's own access token, obtained from auth-service with the
 *       client-credentials grant and cached until it expires.</li>
 *   <li>Connect and read timeouts come from {@code spring.http.clients.*}.</li>
 * </ul>
 */
@Configuration(proxyBeanMethods = false)
@ImportHttpServices(group = "product-service", types = ProductClient.class)
@ImportHttpServices(group = "inventory-service", types = InventoryClient.class)
class HttpClientConfig {

    static final String REGISTRATION_ID = "order-service";

    private static final Authentication SERVICE_PRINCIPAL = new AnonymousAuthenticationToken(
            REGISTRATION_ID, REGISTRATION_ID, AuthorityUtils.createAuthorityList("ROLE_SERVICE"));

    /** Works outside an HTTP request too (scheduled jobs, Kafka listeners). */
    @Bean
    OAuth2AuthorizedClientManager authorizedClientManager(ClientRegistrationRepository registrations,
            OAuth2AuthorizedClientService authorizedClients) {
        var manager = new AuthorizedClientServiceOAuth2AuthorizedClientManager(registrations, authorizedClients);
        manager.setAuthorizedClientProvider(OAuth2AuthorizedClientProviderBuilder.builder().clientCredentials().build());
        return manager;
    }

    @Bean
    RestClientHttpServiceGroupConfigurer serviceTokenConfigurer(OAuth2AuthorizedClientManager manager) {
        OAuth2ClientHttpRequestInterceptor interceptor = new OAuth2ClientHttpRequestInterceptor(manager);
        interceptor.setClientRegistrationIdResolver(request -> REGISTRATION_ID);
        // One cached token for the service, not one per end user.
        interceptor.setPrincipalResolver(request -> SERVICE_PRINCIPAL);
        return new RestClientHttpServiceGroupConfigurer() {
            @Override
            public void configureGroups(HttpServiceGroupConfigurer.Groups<RestClient.Builder> groups) {
                groups.forEachClient((group, builder) -> builder.requestInterceptor(interceptor));
            }
        };
    }
}
