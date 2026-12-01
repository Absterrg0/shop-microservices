package com.example.shop.order.client;

import static org.assertj.core.api.Assertions.assertThat;

import com.example.shop.common.web.ApiException;
import io.github.resilience4j.circuitbreaker.CallNotPermittedException;
import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.ResourceAccessException;
import tools.jackson.databind.json.JsonMapper;

class DownstreamErrorsTest {

    @Test
    void conflictPassesThroughWithDownstreamDetail() {
        byte[] body = """
                {"title":"Conflict","status":409,"detail":"Insufficient stock: product 3"}
                """.getBytes(StandardCharsets.UTF_8);
        HttpHeaders headers = new HttpHeaders();
        headers.add(HttpHeaders.CONTENT_TYPE, "application/problem+json");
        var conflict = HttpClientErrorException.create(HttpStatus.CONFLICT, "Conflict", headers, body,
                StandardCharsets.UTF_8);
        // RestClient installs a body converter on the exceptions it throws; mimic that here.
        JsonMapper jsonMapper = JsonMapper.builder().build();
        conflict.setBodyConvertFunction(type -> jsonMapper.readValue(body, type.resolve()));

        RuntimeException translated = DownstreamErrors.translate("inventory-service", conflict);

        assertThat(translated).isInstanceOfSatisfying(ApiException.class, e -> {
            assertThat(e.getStatus()).isEqualTo(HttpStatus.CONFLICT);
            assertThat(e.getMessage()).isEqualTo("Insufficient stock: product 3");
        });
    }

    @Test
    void openCircuitBecomesServiceUnavailable() {
        CircuitBreaker breaker = CircuitBreaker.ofDefaults("inventory-service");
        breaker.transitionToOpenState();

        RuntimeException translated = DownstreamErrors.translate("inventory-service",
                CallNotPermittedException.createCallNotPermittedException(breaker));

        assertThat(translated).isInstanceOfSatisfying(ApiException.class, e -> {
            assertThat(e.getStatus()).isEqualTo(HttpStatus.SERVICE_UNAVAILABLE);
            assertThat(e.getMessage()).contains("circuit open");
        });
    }

    @Test
    void timeoutBecomesServiceUnavailable() {
        RuntimeException translated = DownstreamErrors.translate("product-service",
                new ResourceAccessException("Read timed out", new IOException("timeout")));

        assertThat(translated).isInstanceOfSatisfying(ApiException.class,
                e -> assertThat(e.getStatus()).isEqualTo(HttpStatus.SERVICE_UNAVAILABLE));
    }

    @Test
    void unexpectedClientErrorBecomesBadGateway() {
        RuntimeException translated = DownstreamErrors.translate("inventory-service",
                HttpClientErrorException.create(HttpStatus.FORBIDDEN, "Forbidden", new HttpHeaders(), new byte[0],
                        StandardCharsets.UTF_8));

        assertThat(translated).isInstanceOfSatisfying(ApiException.class,
                e -> assertThat(e.getStatus()).isEqualTo(HttpStatus.BAD_GATEWAY));
    }
}
