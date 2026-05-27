package com.amazon.aws.tray_app.registration.controller;

import com.amazon.aws.tray_app.registration.client.RegistryClient;
import com.amazon.aws.tray_app.registration.dto.RegistryStatus;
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
