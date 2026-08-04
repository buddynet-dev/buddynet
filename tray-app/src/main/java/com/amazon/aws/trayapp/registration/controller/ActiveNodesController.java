package com.amazon.aws.trayapp.registration.controller;

import com.amazon.aws.trayapp.registration.client.RegistryClient;
import com.amazon.aws.trayapp.registration.dto.ActiveNodeResponse;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

@RestController
public class ActiveNodesController {

    private final RegistryClient registryClient;

    public ActiveNodesController(RegistryClient registryClient) {
        this.registryClient = registryClient;
    }

    @GetMapping("/nodes")
    public List<ActiveNodeResponse> getActiveNodes() {
        return registryClient.getActiveNodes();
    }
}
