package com.example.shop.ops;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

import com.example.shop.ops.OpsDtos.BreakerView;
import com.example.shop.ops.OpsDtos.PodView;

class ClusterServiceTest {

    private static final Instant NOW = Instant.parse("2026-12-04T10:00:00Z");

    @Test
    void readsCircuitBreakerStateAndFailureRate() {
        String metrics = """
                # HELP resilience4j_circuitbreaker_state The states of the circuit breaker
                resilience4j_circuitbreaker_state{application="order-service",name="inventory-service",state="closed"} 0.0
                resilience4j_circuitbreaker_state{application="order-service",name="inventory-service",state="open"} 1.0
                resilience4j_circuitbreaker_state{application="order-service",name="product-service",state="closed"} 1.0
                resilience4j_circuitbreaker_state{application="order-service",name="product-service",state="open"} 0.0
                resilience4j_circuitbreaker_failure_rate{application="order-service",name="inventory-service"} 100.0
                resilience4j_circuitbreaker_failure_rate{application="order-service",name="product-service"} -1.0
                jvm_threads_live_threads{application="order-service"} 42.0
                """;

        assertThat(ClusterService.parseBreakers(metrics)).containsExactly(
                new BreakerView("inventory-service", "open", 100.0),
                new BreakerView("product-service", "closed", null));
    }

    @Test
    void podStatusMatchesKubectl() {
        Map<String, Object> crashing = Map.of(
                "metadata", Map.of("name", "api-gateway-1", "labels", Map.of("app", "api-gateway"),
                        "creationTimestamp", "2026-12-04T09:58:00Z"),
                "status", Map.of("phase", "Running", "podIP", "10.0.0.7", "containerStatuses", List.of(Map.of(
                        "ready", false, "restartCount", 3,
                        "state", Map.of("waiting", Map.of("reason", "CrashLoopBackOff"))))));

        PodView view = ClusterService.toPodView(crashing, NOW);

        assertThat(view.status()).isEqualTo("CrashLoopBackOff");
        assertThat(view.restarts()).isEqualTo(3);
        assertThat(view.ageSeconds()).isEqualTo(120);
        assertThat(view.ready()).isFalse();
    }

    @Test
    void deletedPodShowsTerminating() {
        Map<String, Object> deleting = Map.of(
                "metadata", Map.of("name", "p", "deletionTimestamp", "2026-12-04T09:59:59Z"),
                "status", Map.of("phase", "Running", "containerStatuses",
                        List.of(Map.of("ready", true, "state", Map.of("running", Map.of())))));

        assertThat(ClusterService.toPodView(deleting, NOW).status()).isEqualTo("Terminating");
    }

    @Test
    void runningButNotReadyShowsStarting() {
        Map<String, Object> starting = Map.of(
                "metadata", Map.of("name", "p"),
                "status", Map.of("phase", "Running", "containerStatuses",
                        List.of(Map.of("ready", false, "state", Map.of("running", Map.of())))));

        assertThat(ClusterService.toPodView(starting, NOW).status()).isEqualTo("Starting");
    }

    @Test
    void probePodSatisfiesRestrictedPodSecurity() {
        Map<String, Object> pod = ClusterService.probePod("netpol-probe-abc", "http://x");

        assertThat(Tree.bool(pod, "spec", "securityContext", "runAsNonRoot")).isTrue();
        Object container = Tree.list(pod, "spec", "containers").getFirst();
        assertThat(Tree.bool(container, "securityContext", "allowPrivilegeEscalation")).isFalse();
        assertThat(Tree.list(container, "securityContext", "capabilities", "drop")).containsExactly("ALL");
    }
}
