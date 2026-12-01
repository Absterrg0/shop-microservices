package com.example.shop.auth.client;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.example.shop.auth.client.ServiceClientProperties.ServiceClient;
import com.example.shop.auth.token.TokenService;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;

class ClientCredentialsControllerTest {

    private final TokenService tokenService = mock(TokenService.class);
    private final ClientCredentialsController controller = new ClientCredentialsController(
            new ServiceClientProperties(List.of(new ServiceClient("order-service", "s3cret!", List.of("SERVICE")))),
            tokenService);

    @Test
    void issuesTokenForValidBasicCredentials() {
        when(tokenService.issueForClient(eq("order-service"), anyList()))
                .thenReturn(new TokenService.IssuedToken("jwt", 3600, Instant.now()));

        ResponseEntity<Map<String, Object>> response = controller.token(basic("order-service", "s3cret%21"),
                "client_credentials", null, null);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(response.getBody()).containsEntry("access_token", "jwt").containsEntry("token_type", "Bearer");
    }

    @Test
    void rejectsWrongSecret() {
        ResponseEntity<Map<String, Object>> response = controller.token(basic("order-service", "nope"),
                "client_credentials", null, null);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
        assertThat(response.getBody()).containsEntry("error", "invalid_client");
    }

    @Test
    void rejectsOtherGrantTypes() {
        ResponseEntity<Map<String, Object>> response = controller.token(basic("order-service", "s3cret%21"),
                "password", null, null);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(response.getBody()).containsEntry("error", "unsupported_grant_type");
    }

    /** Spring Security URL-encodes id and secret before Base64, so the test does too. */
    private static String basic(String id, String urlEncodedSecret) {
        return "Basic " + Base64.getEncoder()
                .encodeToString((id + ":" + urlEncodedSecret).getBytes(StandardCharsets.UTF_8));
    }
}
