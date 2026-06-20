package com.amazon.aws.tray_app.config;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;

/**
 * REST controller for reading/writing the user config file at
 * ~/.config/tray-app/application.properties from the dashboard UI.
 */
@RestController
@RequestMapping("/settings")
public class SettingsController {

    private static final Logger log = LoggerFactory.getLogger(SettingsController.class);
    private static final Path DEFAULT_CONFIG_FILE = Path.of(
            System.getProperty("user.home"), ".config", "tray-app", "application.properties");

    private final Path configFile;
    private final NetworkInterfaceService networkInterfaceService;
    private final String currentRegistryUrl;
    private final String currentNodeInterface;
    private final int currentServerPort;

    @Autowired
    public SettingsController(
            RegistryProperties registryProperties,
            @Value("${node.interface:}") String nodeInterface,
            @Value("${node.port:8080}") int nodePort,
            NetworkInterfaceService networkInterfaceService) {
        this(registryProperties, nodeInterface, nodePort, networkInterfaceService, DEFAULT_CONFIG_FILE);
    }

    SettingsController(
            RegistryProperties registryProperties,
            String nodeInterface,
            int nodePort,
            NetworkInterfaceService networkInterfaceService,
            Path configFile) {
        this.configFile = configFile;
        this.networkInterfaceService = networkInterfaceService;
        this.currentRegistryUrl = registryProperties.url();
        this.currentNodeInterface = nodeInterface;
        this.currentServerPort = nodePort;
    }

    /**
     * Returns the current runtime settings (sourced from the config file + defaults).
     */
    @GetMapping
    public Map<String, Object> getSettings() {
        return Map.of(
                "registryUrl", currentRegistryUrl,
                "nodeInterface", currentNodeInterface,
                "serverPort", currentServerPort
        );
    }

    /**
     * Returns available network interfaces with their IPv4 addresses.
     */
    @GetMapping("/interfaces")
    public List<NetworkInterfaceInfo> getInterfaces() {
        return networkInterfaceService.listIpv4Interfaces();
    }

    /**
     * Writes updated settings to the config file.
     * The application needs a restart for changes to take effect.
     */
    @PutMapping
    public ResponseEntity<String> saveSettings(@RequestBody SettingsRequest request) {
        try {
            Files.createDirectories(configFile.getParent());

            // Read existing lines, update known keys, preserve unknown keys
            Map<String, String> props = new LinkedHashMap<>();
            if (Files.exists(configFile)) {
                for (String line : Files.readAllLines(configFile)) {
                    String trimmed = line.strip();
                    if (trimmed.startsWith("#") || trimmed.isEmpty()) continue;
                    int eq = trimmed.indexOf('=');
                    if (eq > 0) {
                        props.put(trimmed.substring(0, eq).strip(), trimmed.substring(eq + 1).strip());
                    }
                }
            }

            // Apply new values
            if (request.registryUrl() != null && !request.registryUrl().isBlank()) {
                props.put("registry.url", request.registryUrl());
            }
            if (request.nodeInterface() != null) {
                if (request.nodeInterface().isBlank()) {
                    props.remove("node.interface");
                } else {
                    props.put("node.interface", request.nodeInterface());
                }
            }
            if (request.serverPort() > 0) {
                props.put("node.port", String.valueOf(request.serverPort()));
            }

            // Write back
            List<String> lines = new ArrayList<>();
            for (var entry : props.entrySet()) {
                lines.add(entry.getKey() + "=" + entry.getValue());
            }
            Files.writeString(configFile, String.join("\n", lines) + "\n");

            log.info("Settings saved to {}", configFile);
            return ResponseEntity.ok("saved");
        } catch (IOException e) {
            log.error("Failed to save settings", e);
            return ResponseEntity.internalServerError().body("failed to write config: " + e.getMessage());
        }
    }

    public record SettingsRequest(String registryUrl, String nodeInterface, int serverPort) {}
}
