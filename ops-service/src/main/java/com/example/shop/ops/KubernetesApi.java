package com.example.shop.ops;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.net.http.HttpClient;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.GeneralSecurityException;
import java.security.KeyStore;
import java.security.cert.Certificate;
import java.security.cert.CertificateFactory;
import java.time.Duration;
import java.util.Map;

import javax.net.ssl.SSLContext;
import javax.net.ssl.TrustManagerFactory;

import org.springframework.core.ParameterizedTypeReference;
import org.springframework.http.MediaType;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;

import com.example.shop.common.web.ApiException;

/**
 * Minimal client for the Kubernetes REST API, authenticated as the pod's service account.
 * What the account may do is decided by its Role in the cluster, not by this code.
 */
@Component
public class KubernetesApi {

    static final ParameterizedTypeReference<Map<String, Object>> JSON = new ParameterizedTypeReference<>() { };

    private static final Path ACCOUNT = Path.of("/var/run/secrets/kubernetes.io/serviceaccount");
    private static final MediaType MERGE_PATCH = MediaType.parseMediaType("application/merge-patch+json");
    private static final MediaType STRATEGIC_MERGE_PATCH =
            MediaType.parseMediaType("application/strategic-merge-patch+json");

    private final RestClient client;

    public KubernetesApi(OpsProperties properties) {
        this.client = Files.exists(ACCOUNT.resolve("token")) ? build(properties.apiServer()) : null;
    }

    public boolean available() {
        return client != null;
    }

    public Map<String, Object> get(String path) {
        return require().get().uri(path).retrieve().body(JSON);
    }

    public String getText(String path) {
        // The log endpoint answers text/plain but only accepts a wildcard Accept header.
        return require().get().uri(path).accept(MediaType.ALL).retrieve().body(String.class);
    }

    public Map<String, Object> create(String path, Object body) {
        return require().post().uri(path).contentType(MediaType.APPLICATION_JSON).body(body).retrieve().body(JSON);
    }

    public void delete(String path) {
        require().delete().uri(path).retrieve().toBodilessEntity();
    }

    public void mergePatch(String path, Object body) {
        require().patch().uri(path).contentType(MERGE_PATCH).body(body).retrieve().toBodilessEntity();
    }

    public void strategicMergePatch(String path, Object body) {
        require().patch().uri(path).contentType(STRATEGIC_MERGE_PATCH).body(body).retrieve().toBodilessEntity();
    }

    private RestClient require() {
        if (client == null) {
            throw ApiException.serviceUnavailable(
                    "Cluster controls need Kubernetes. ops-service is not running inside a cluster.", null);
        }
        return client;
    }

    private static RestClient build(String apiServer) {
        HttpClient http = HttpClient.newBuilder()
                .sslContext(trustClusterCa(ACCOUNT.resolve("ca.crt")))
                .connectTimeout(Duration.ofSeconds(3))
                .build();
        JdkClientHttpRequestFactory requestFactory = new JdkClientHttpRequestFactory(http);
        requestFactory.setReadTimeout(Duration.ofSeconds(10));
        return RestClient.builder()
                .baseUrl(apiServer)
                .requestFactory(requestFactory)
                // Read the token on every call: Kubernetes rotates projected service account tokens.
                .requestInterceptor((request, body, execution) -> {
                    request.getHeaders().setBearerAuth(Files.readString(ACCOUNT.resolve("token")).trim());
                    return execution.execute(request, body);
                })
                .build();
    }

    private static SSLContext trustClusterCa(Path caFile) {
        try (InputStream in = Files.newInputStream(caFile)) {
            KeyStore trustStore = KeyStore.getInstance(KeyStore.getDefaultType());
            trustStore.load(null, null);
            int index = 0;
            for (Certificate certificate : CertificateFactory.getInstance("X.509").generateCertificates(in)) {
                trustStore.setCertificateEntry("cluster-ca-" + index++, certificate);
            }
            TrustManagerFactory trust = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm());
            trust.init(trustStore);
            SSLContext ssl = SSLContext.getInstance("TLS");
            ssl.init(null, trust.getTrustManagers(), null);
            return ssl;
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("Cannot load the cluster CA certificate", e);
        }
    }
}
