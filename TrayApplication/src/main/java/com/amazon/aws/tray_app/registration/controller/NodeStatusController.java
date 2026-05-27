package com.amazon.aws.tray_app.registration.controller;

import com.amazon.aws.tray_app.registration.client.RegistryClient;
import com.amazon.aws.tray_app.registration.model.NodeStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
public class NodeStatusController {

    private final RegistryClient registryClient;

    public NodeStatusController(RegistryClient registryClient) {
        this.registryClient = registryClient;
    }

    @GetMapping("/node/status")
    public NodeStatus getStatus() {
        return registryClient.getNodeStatus();
    }
}
