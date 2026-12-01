package com.example.shop.auth.client;

import com.example.shop.auth.client.ServiceClientProperties.ServiceClient;
import com.example.shop.auth.token.TokenService;
import com.example.shop.auth.token.TokenService.IssuedToken;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Base64;
import java.util.Map;
import java.util.Optional;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * Minimal OAuth 2.0 token endpoint (RFC 6749, section 4.4) for the client-credentials grant.
 * Services use it to call each other with their own identity instead of a user's token.
 * The gateway does not route to it; only services inside the network can reach it.
 */
@RestController
public class ClientCredentialsController {

    private final ServiceClientProperties clients;
    private final TokenService tokenService;

    public ClientCredentialsController(ServiceClientProperties clients, TokenService tokenService) {
        this.clients = clients;
        this.tokenService = tokenService;
    }

    @PostMapping(path = "/oauth2/token", consumes = MediaType.APPLICATION_FORM_URLENCODED_VALUE)
    ResponseEntity<Map<String, Object>> token(
            @RequestHeader(name = HttpHeaders.AUTHORIZATION, required = false) String authorization,
            @RequestParam(name = "grant_type", required = false) String grantType,
            @RequestParam(name = "client_id", required = false) String formClientId,
            @RequestParam(name = "client_secret", required = false) String formClientSecret) {

        if (!"client_credentials".equals(grantType)) {
            return error(HttpStatus.BAD_REQUEST, "unsupported_grant_type");
        }
        String[] credentials = basicCredentials(authorization)
                .orElse(new String[] {formClientId, formClientSecret});
        Optional<ServiceClient> client = authenticate(credentials[0], credentials[1]);
        if (client.isEmpty()) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED)
                    .header(HttpHeaders.WWW_AUTHENTICATE, "Basic realm=\"auth-service\"")
                    .cacheControl(CacheControl.noStore())
                    .body(Map.of("error", "invalid_client"));
        }
        IssuedToken token = tokenService.issueForClient(client.get().clientId(), client.get().roles());
        return ResponseEntity.ok()
                .cacheControl(CacheControl.noStore())
                .body(Map.of(
                        "access_token", token.value(),
                        "token_type", "Bearer",
                        "expires_in", token.expiresInSeconds()));
    }

    private Optional<ServiceClient> authenticate(String clientId, String clientSecret) {
        if (clientId == null || clientSecret == null) {
            return Optional.empty();
        }
        return clients.serviceClients().stream()
                .filter(c -> c.clientId().equals(clientId))
                .filter(c -> c.clientSecret() != null && !c.clientSecret().isBlank())
                .filter(c -> constantTimeEquals(c.clientSecret(), clientSecret))
                .findFirst();
    }

    /** Spring Security's client URL-encodes the id and secret before Base64 (RFC 6749, 2.3.1). */
    static Optional<String[]> basicCredentials(String authorization) {
        if (authorization == null || !authorization.regionMatches(true, 0, "Basic ", 0, 6)) {
            return Optional.empty();
        }
        try {
            String decoded = new String(Base64.getDecoder().decode(authorization.substring(6).trim()),
                    StandardCharsets.UTF_8);
            int colon = decoded.indexOf(':');
            if (colon < 0) {
                return Optional.empty();
            }
            return Optional.of(new String[] {
                    URLDecoder.decode(decoded.substring(0, colon), StandardCharsets.UTF_8),
                    URLDecoder.decode(decoded.substring(colon + 1), StandardCharsets.UTF_8)});
        } catch (IllegalArgumentException e) {
            return Optional.empty();
        }
    }

    private static boolean constantTimeEquals(String expected, String actual) {
        try {
            MessageDigest sha = MessageDigest.getInstance("SHA-256");
            byte[] a = sha.digest(expected.getBytes(StandardCharsets.UTF_8));
            byte[] b = sha.digest(actual.getBytes(StandardCharsets.UTF_8));
            return MessageDigest.isEqual(a, b);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    private static ResponseEntity<Map<String, Object>> error(HttpStatus status, String code) {
        return ResponseEntity.status(status).cacheControl(CacheControl.noStore()).body(Map.of("error", code));
    }
}
