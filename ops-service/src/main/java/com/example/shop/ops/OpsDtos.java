package com.example.shop.ops;

import java.util.List;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;

public final class OpsDtos {

    private OpsDtos() {
    }

    public record Overview(boolean kubernetes, String namespace, List<PodView> pods,
            List<DeploymentView> deployments, List<AutoscalerView> autoscalers, List<EventView> events,
            List<RegistryApp> registry, List<BreakerView> breakers, List<String> errors) {
    }

    public record PodView(String name, String app, String status, boolean ready, int restarts, long ageSeconds,
            String ip) {
    }

    public record DeploymentView(String name, int desired, int ready, int updated, boolean controllable) {
    }

    public record AutoscalerView(String name, int min, int max, int current, Integer cpuPercent,
            Integer targetPercent) {
    }

    public record EventView(long ageSeconds, String type, String reason, String object, String message) {
    }

    public record RegistryApp(String name, List<RegistryInstance> instances) {
    }

    public record RegistryInstance(String id, String ip, String status) {
    }

    public record BreakerView(String name, String state, Double failureRatePercent) {
    }

    public record ScaleRequest(@NotNull @Min(0) @Max(10) Integer replicas) {
    }

    /** What happened, and the kubectl command that does the same thing. */
    public record ActionResult(String message, String kubectl) {
    }

    public record ProbeResult(String fromNamespace, String target, boolean reached, long millis, String output) {
    }

    public record RbacResult(String attempted, int status, String message) {
    }
}
