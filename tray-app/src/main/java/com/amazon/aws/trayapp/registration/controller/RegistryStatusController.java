package com.amazon.aws.trayapp.registration.controller;

import com.amazon.aws.trayapp.registration.client.RegistryClient;
import com.amazon.aws.trayapp.registration.dto.RegistryStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
public class RegistryStatusController {

    private final RegistryClient registryClient;

    public RegistryStatusController(RegistryClient registryClient) {
        this.registryClient = registryClient;
    }

    @GetMapping("/registry/status")
    public RegistryStatus getStatus() {
        return registryClient.getRegistryStatus();
    }
}
