package com.example.shop.ops;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.function.Supplier;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.MediaType;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Service;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.RestClient;

import com.example.shop.common.web.ApiException;
import com.example.shop.ops.OpsDtos.ActionResult;
import com.example.shop.ops.OpsDtos.AutoscalerView;
import com.example.shop.ops.OpsDtos.BreakerView;
import com.example.shop.ops.OpsDtos.DeploymentView;
import com.example.shop.ops.OpsDtos.EventView;
import com.example.shop.ops.OpsDtos.Overview;
import com.example.shop.ops.OpsDtos.PodView;
import com.example.shop.ops.OpsDtos.ProbeResult;
import com.example.shop.ops.OpsDtos.RbacResult;
import com.example.shop.ops.OpsDtos.RegistryApp;
import com.example.shop.ops.OpsDtos.RegistryInstance;

@Service
public class ClusterService {

    private static final Logger log = LoggerFactory.getLogger(ClusterService.class);
    private static final Pattern NAME = Pattern.compile("[a-z0-9]([-a-z0-9]{0,61}[a-z0-9])?");
    private static final Pattern METRIC =
            Pattern.compile("^(resilience4j_circuitbreaker_(?:state|failure_rate))\\{([^}]*)}\\s+(\\S+)");
    private static final Pattern LABEL = Pattern.compile("(\\w+)=\"([^\"]*)\"");
    private static final int MAX_EVENTS = 12;

    private final KubernetesApi kube;
    private final OpsProperties properties;
    private final RestClient http;

    public ClusterService(KubernetesApi kube, OpsProperties properties) {
        this.kube = kube;
        this.properties = properties;
        SimpleClientHttpRequestFactory requestFactory = new SimpleClientHttpRequestFactory();
        requestFactory.setConnectTimeout(Duration.ofSeconds(2));
        requestFactory.setReadTimeout(Duration.ofSeconds(3));
        this.http = RestClient.builder().requestFactory(requestFactory).build();
    }

    // ---------- Reading ----------

    public Overview overview() {
        List<String> errors = new ArrayList<>();
        String ns = properties.namespace();
        boolean inCluster = kube.available();
        List<PodView> pods = inCluster ? attempt("pods", errors, () -> pods(ns)) : List.of();
        List<DeploymentView> deployments = inCluster ? attempt("deployments", errors, () -> deployments(ns)) : List.of();
        List<AutoscalerView> autoscalers = inCluster ? attempt("autoscalers", errors, () -> autoscalers(ns)) : List.of();
        List<EventView> events = inCluster ? attempt("events", errors, () -> events(ns)) : List.of();
        List<RegistryApp> registry = attempt("Eureka registry", errors, this::registry);
        List<BreakerView> breakers = attempt("circuit breakers", errors, this::breakers);
        return new Overview(inCluster, ns, pods, deployments, autoscalers, events, registry, breakers, errors);
    }

    private List<PodView> pods(String ns) {
        Instant now = Instant.now();
        return Tree.list(kube.get("/api/v1/namespaces/" + ns + "/pods"), "items").stream()
                .map(pod -> toPodView(pod, now))
                .sorted(Comparator.comparing(PodView::app, Comparator.nullsLast(Comparator.naturalOrder()))
                        .thenComparing(PodView::name))
                .toList();
    }

    static PodView toPodView(Object pod, Instant now) {
        List<Object> containers = Tree.list(pod, "status", "containerStatuses");
        boolean ready = !containers.isEmpty() && containers.stream().allMatch(c -> Tree.bool(c, "ready"));
        int restarts = containers.stream().mapToInt(c -> Tree.num(c, "restartCount")).sum();
        return new PodView(
                Tree.str(pod, "metadata", "name"),
                Tree.str(pod, "metadata", "labels", "app"),
                podStatus(pod, containers, ready),
                ready,
                restarts,
                ageSeconds(Tree.str(pod, "metadata", "creationTimestamp"), now),
                Tree.str(pod, "status", "podIP"));
    }

    /** The same word kubectl get pods shows in its STATUS column, for the common cases. */
    static String podStatus(Object pod, List<Object> containers, boolean ready) {
        if (Tree.at(pod, "metadata", "deletionTimestamp") != null) {
            return "Terminating";
        }
        for (Object container : containers) {
            String waiting = Tree.str(container, "state", "waiting", "reason");
            if (waiting != null) {
                return waiting;
            }
            String terminated = Tree.str(container, "state", "terminated", "reason");
            if (terminated != null) {
                return terminated;
            }
        }
        String phase = Tree.str(pod, "status", "phase");
        if ("Running".equals(phase) && !ready) {
            return "Starting";
        }
        return phase == null ? "Unknown" : phase;
    }

    private List<DeploymentView> deployments(String ns) {
        return Tree.list(kube.get("/apis/apps/v1/namespaces/" + ns + "/deployments"), "items").stream()
                .map(d -> {
                    String name = Tree.str(d, "metadata", "name");
                    return new DeploymentView(name, Tree.num(d, "spec", "replicas"),
                            Tree.num(d, "status", "readyReplicas"), Tree.num(d, "status", "updatedReplicas"),
                            properties.scalableDeployments().contains(name));
                })
                .sorted(Comparator.comparing(DeploymentView::name))
                .toList();
    }

    private List<AutoscalerView> autoscalers(String ns) {
        return Tree.list(kube.get("/apis/autoscaling/v2/namespaces/" + ns + "/horizontalpodautoscalers"), "items")
                .stream()
                .map(h -> {
                    Object metric = Tree.list(h, "status", "currentMetrics").stream().findFirst().orElse(null);
                    Object target = Tree.list(h, "spec", "metrics").stream().findFirst().orElse(null);
                    return new AutoscalerView(Tree.str(h, "metadata", "name"), Tree.num(h, "spec", "minReplicas"),
                            Tree.num(h, "spec", "maxReplicas"), Tree.num(h, "status", "currentReplicas"),
                            Tree.optionalNum(metric, "resource", "current", "averageUtilization"),
                            Tree.optionalNum(target, "resource", "target", "averageUtilization"));
                })
                .sorted(Comparator.comparing(AutoscalerView::name))
                .toList();
    }

    private List<EventView> events(String ns) {
        Instant now = Instant.now();
        return Tree.list(kube.get("/api/v1/namespaces/" + ns + "/events"), "items").stream()
                .map(e -> {
                    String time = firstNonNull(Tree.str(e, "lastTimestamp"), Tree.str(e, "eventTime"),
                            Tree.str(e, "metadata", "creationTimestamp"));
                    return new EventView(ageSeconds(time, now), Tree.str(e, "type"), Tree.str(e, "reason"),
                            Tree.str(e, "involvedObject", "kind") + "/" + Tree.str(e, "involvedObject", "name"),
                            Tree.str(e, "message"));
                })
                .sorted(Comparator.comparingLong(EventView::ageSeconds))
                .limit(MAX_EVENTS)
                .toList();
    }

    private List<RegistryApp> registry() {
        Map<String, Object> body = http.get().uri(properties.discoveryUrl() + "/eureka/apps")
                .accept(MediaType.APPLICATION_JSON).retrieve().body(KubernetesApi.JSON);
        return Tree.list(body, "applications", "application").stream()
                .map(app -> new RegistryApp(Tree.str(app, "name"), Tree.list(app, "instance").stream()
                        .map(i -> new RegistryInstance(Tree.str(i, "instanceId"), Tree.str(i, "ipAddr"),
                                Tree.str(i, "status")))
                        .toList()))
                .sorted(Comparator.comparing(RegistryApp::name))
                .toList();
    }

    private List<BreakerView> breakers() {
        String metrics = http.get().uri(properties.orderServiceUrl() + "/actuator/prometheus")
                .retrieve().body(String.class);
        return parseBreakers(metrics == null ? "" : metrics);
    }

    /** Reads order-service's Resilience4j gauges from its Prometheus endpoint. */
    static List<BreakerView> parseBreakers(String metrics) {
        Map<String, String> states = new LinkedHashMap<>();
        Map<String, Double> failureRates = new HashMap<>();
        for (String line : metrics.split("\n")) {
            Matcher m = METRIC.matcher(line);
            if (!m.find()) {
                continue;
            }
            Map<String, String> labels = new HashMap<>();
            Matcher label = LABEL.matcher(m.group(2));
            while (label.find()) {
                labels.put(label.group(1), label.group(2));
            }
            String name = labels.get("name");
            double value = Double.parseDouble(m.group(3));
            if (name == null) {
                continue;
            }
            if (m.group(1).endsWith("_state")) {
                states.putIfAbsent(name, "unknown");
                if (value == 1.0) {
                    states.put(name, labels.get("state"));
                }
            } else {
                failureRates.put(name, value < 0 ? null : value);
            }
        }
        return states.entrySet().stream()
                .map(e -> new BreakerView(e.getKey(), e.getValue(), failureRates.get(e.getKey())))
                .sorted(Comparator.comparing(BreakerView::name))
                .toList();
    }

    // ---------- Actions ----------

    public ActionResult deletePod(String name) {
        String ns = properties.namespace();
        validName(name);
        call(() -> {
            kube.delete("/api/v1/namespaces/" + ns + "/pods/" + name);
            return null;
        });
        log.info("Deleted pod {} from the dashboard", name);
        return new ActionResult("Pod " + name + " deleted. Its Deployment or StatefulSet starts a replacement.",
                "kubectl -n " + ns + " delete pod " + name);
    }

    public ActionResult scale(String deployment, int replicas) {
        String ns = properties.namespace();
        controllable(deployment);
        if (replicas > properties.maxReplicas()) {
            throw ApiException.badRequest("The dashboard allows at most " + properties.maxReplicas()
                    + " replicas, to protect the demo machine.");
        }
        call(() -> {
            kube.mergePatch("/apis/apps/v1/namespaces/" + ns + "/deployments/" + deployment + "/scale",
                    Map.of("spec", Map.of("replicas", replicas)));
            return null;
        });
        log.info("Scaled {} to {} from the dashboard", deployment, replicas);
        return new ActionResult(deployment + " scaled to " + replicas + ".",
                "kubectl -n " + ns + " scale deployment/" + deployment + " --replicas=" + replicas);
    }

    public ActionResult restart(String deployment) {
        String ns = properties.namespace();
        controllable(deployment);
        // What kubectl rollout restart does: change a pod template annotation so the Deployment rolls.
        Map<String, Object> patch = Map.of("spec", Map.of("template", Map.of("metadata",
                Map.of("annotations", Map.of("kubectl.kubernetes.io/restartedAt", Instant.now().toString())))));
        call(() -> {
            kube.strategicMergePatch("/apis/apps/v1/namespaces/" + ns + "/deployments/" + deployment, patch);
            return null;
        });
        log.info("Restarted {} from the dashboard", deployment);
        return new ActionResult(deployment + " is rolling: new pods start, and old ones stop once the new ones are ready.",
                "kubectl -n " + ns + " rollout restart deployment/" + deployment);
    }

    /**
     * Sends the same request to product-service from a pod inside the namespace and from a pod in another
     * namespace. The NetworkPolicies allow the first and drop the second.
     */
    public List<ProbeResult> networkTest() {
        String ns = properties.namespace();
        String target = "http://product-service." + ns + ".svc.cluster.local:8082/actuator/health/readiness";
        try (ExecutorService pool = Executors.newVirtualThreadPerTaskExecutor()) {
            Future<ProbeResult> inside = pool.submit(() -> probe(ns, target));
            Future<ProbeResult> outside = pool.submit(() -> probe(properties.probeNamespace(), target));
            return List.of(inside.get(), outside.get());
        } catch (Exception e) {
            if (e.getCause() instanceof ApiException api) {
                throw api;
            }
            throw ApiException.serviceUnavailable("The network test failed: " + e.getMessage(), e);
        }
    }

    private ProbeResult probe(String namespace, String target) throws InterruptedException {
        String name = "netpol-probe-" + UUID.randomUUID().toString().substring(0, 6);
        String base = "/api/v1/namespaces/" + namespace + "/pods";
        call(() -> kube.create(base, probePod(name, target)));
        long start = System.nanoTime();
        try {
            String phase = null;
            for (int i = 0; i < 45 && !"Succeeded".equals(phase) && !"Failed".equals(phase); i++) {
                Thread.sleep(1000);
                phase = Tree.str(kube.get(base + "/" + name), "status", "phase");
            }
            String output = call(() -> kube.getText(base + "/" + name + "/log"));
            output = output == null ? "" : output.strip();
            return new ProbeResult(namespace, target, output.contains("REACHED"),
                    Duration.ofNanos(System.nanoTime() - start).toMillis(), output);
        } finally {
            try {
                kube.delete(base + "/" + name);
            } catch (RuntimeException e) {
                log.warn("Could not delete probe pod {}/{}: {}", namespace, name, e.getMessage());
            }
        }
    }

    static Map<String, Object> probePod(String name, String target) {
        String script = "wget -T 4 -q -O - " + target + " && echo && echo REACHED || echo BLOCKED";
        return Map.of(
                "apiVersion", "v1",
                "kind", "Pod",
                "metadata", Map.of("name", name, "labels", Map.of("app", "netpol-probe")),
                "spec", Map.of(
                        "restartPolicy", "Never",
                        "activeDeadlineSeconds", 40,
                        "automountServiceAccountToken", false,
                        "enableServiceLinks", false,
                        // Must satisfy the restricted Pod Security Standard both namespaces enforce.
                        "securityContext", Map.of("runAsNonRoot", true, "runAsUser", 65534,
                                "seccompProfile", Map.of("type", "RuntimeDefault")),
                        "containers", List.of(Map.of(
                                "name", "probe",
                                "image", "busybox:1.37",
                                "command", List.of("sh", "-c", script),
                                "resources", Map.of("requests", Map.of("cpu", "10m", "memory", "8Mi"),
                                        "limits", Map.of("memory", "16Mi")),
                                "securityContext", Map.of("allowPrivilegeEscalation", false,
                                        "readOnlyRootFilesystem", true,
                                        "capabilities", Map.of("drop", List.of("ALL")))))));
    }

    /** Asks for something the service account's Role does not grant, to show RBAC refusing it. */
    public RbacResult rbacTest() {
        String attempted = "list Secrets in namespace kube-system";
        try {
            kube.get("/api/v1/namespaces/kube-system/secrets");
            return new RbacResult(attempted, 200, "Allowed. The Role is wider than it should be.");
        } catch (HttpClientErrorException e) {
            return new RbacResult(attempted, e.getStatusCode().value(), e.getResponseBodyAsString());
        }
    }

    // ---------- Helpers ----------

    private void controllable(String deployment) {
        validName(deployment);
        if (!properties.scalableDeployments().contains(deployment)) {
            throw ApiException.badRequest(deployment + " is not one of the services the dashboard may change.");
        }
    }

    private static void validName(String name) {
        if (name == null || !NAME.matcher(name).matches()) {
            throw ApiException.badRequest("Not a valid Kubernetes name.");
        }
    }

    /** Turns Kubernetes API refusals into the matching problem responses. */
    private static <T> T call(Supplier<T> action) {
        try {
            return action.get();
        } catch (HttpClientErrorException.NotFound e) {
            throw ApiException.notFound("Kubernetes has no such object.");
        } catch (HttpClientErrorException.Forbidden e) {
            throw ApiException.forbidden("Kubernetes RBAC refused: " + e.getResponseBodyAsString());
        }
    }

    private static <T> List<T> attempt(String what, List<String> errors, Supplier<List<T>> read) {
        try {
            return read.get();
        } catch (RuntimeException e) {
            log.debug("Could not read {}", what, e);
            errors.add("Could not read " + what + ": " + e.getMessage());
            return List.of();
        }
    }

    static long ageSeconds(String timestamp, Instant now) {
        if (timestamp == null) {
            return 0;
        }
        try {
            return Math.max(0, Duration.between(Instant.parse(timestamp), now).toSeconds());
        } catch (RuntimeException e) {
            return 0;
        }
    }

    @SafeVarargs
    private static <T> T firstNonNull(T... values) {
        for (T value : values) {
            if (value != null) {
                return value;
            }
        }
        return null;
    }
}
