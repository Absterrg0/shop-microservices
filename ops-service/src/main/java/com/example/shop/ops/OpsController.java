package com.example.shop.ops;

import java.util.List;

import jakarta.validation.Valid;

import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import com.example.shop.ops.OpsDtos.ActionResult;
import com.example.shop.ops.OpsDtos.Overview;
import com.example.shop.ops.OpsDtos.ProbeResult;
import com.example.shop.ops.OpsDtos.RbacResult;
import com.example.shop.ops.OpsDtos.ScaleRequest;

/** Cluster controls for the demo dashboard. Admins only; the service account's Role limits the rest. */
@RestController
@RequestMapping("/api/ops")
@PreAuthorize("hasRole('ADMIN')")
public class OpsController {

    private final ClusterService cluster;

    public OpsController(ClusterService cluster) {
        this.cluster = cluster;
    }

    @GetMapping("/overview")
    Overview overview() {
        return cluster.overview();
    }

    @DeleteMapping("/pods/{name}")
    ActionResult deletePod(@PathVariable String name) {
        return cluster.deletePod(name);
    }

    @PostMapping("/deployments/{name}/scale")
    ActionResult scale(@PathVariable String name, @Valid @RequestBody ScaleRequest request) {
        return cluster.scale(name, request.replicas());
    }

    @PostMapping("/deployments/{name}/restart")
    ActionResult restart(@PathVariable String name) {
        return cluster.restart(name);
    }

    @PostMapping("/network-test")
    List<ProbeResult> networkTest() {
        return cluster.networkTest();
    }

    @PostMapping("/rbac-test")
    RbacResult rbacTest() {
        return cluster.rbacTest();
    }
}
