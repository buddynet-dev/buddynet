package com.amazon.aws.tray_app.config;

import com.amazon.aws.tray_app.registration.client.LocalNodeEndpoint;
import com.amazon.aws.tray_app.registration.client.RegistryClientState;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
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
    private final PortSelector portSelector;
    private final RegistryClientState registryClientState;
    private final LocalNodeEndpoint localNodeEndpoint;
    private final String currentNodeInterface;

    @Autowired
    public SettingsController(
            RegistryClientState registryClientState,
            LocalNodeEndpoint localNodeEndpoint,
            NodeProperties nodeProperties,
            PortSelector portSelector,
            NetworkInterfaceService networkInterfaceService) {
        this(registryClientState, localNodeEndpoint, nodeProperties.nodeInterface(),
                networkInterfaceService, DEFAULT_CONFIG_FILE, portSelector);
    }

    SettingsController(
            RegistryClientState registryClientState,
            LocalNodeEndpoint localNodeEndpoint,
            String nodeInterface,
            NetworkInterfaceService networkInterfaceService,
            Path configFile,
            PortSelector portSelector) {
        this.configFile = configFile;
        this.networkInterfaceService = networkInterfaceService;
        this.portSelector = portSelector;
        this.registryClientState = registryClientState;
        this.localNodeEndpoint = localNodeEndpoint;
        this.currentNodeInterface = nodeInterface;
    }

    /**
     * Returns the current runtime settings (sourced from the config file + defaults).
     */
    @GetMapping
    public Map<String, Object> getSettings() {
        return Map.of(
                "registryUrl", registryClientState.registryBaseUrl(),
                "nodeInterface", currentNodeInterface,
                "displayName", localNodeEndpoint.displayName(),
                "serverPort", portSelector.getAvailablePort()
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
        String displayName = normalizedDisplayName(request.displayName());
        if (displayName != null && displayName.length() > 64) {
            return ResponseEntity.badRequest().body("Display name must be 64 characters or fewer");
        }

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
            String newRegistryUrl = null;
            if (request.registryUrl() != null && !request.registryUrl().isBlank()) {
                newRegistryUrl = request.registryUrl().strip();
                props.put("registry.url", newRegistryUrl);
            }
            if (request.nodeInterface() != null) {
                if (request.nodeInterface().isBlank()) {
                    props.remove("node.interface");
                } else {
                    props.put("node.interface", request.nodeInterface());
                }
            }
            boolean updateDisplayName = request.displayName() != null;
            if (updateDisplayName) {
                if (displayName == null) {
                    props.remove("node.display-name");
                } else {
                    props.put("node.display-name", displayName);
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

            if (newRegistryUrl != null) {
                registryClientState.updateRegistryUrl(newRegistryUrl);
                log.info("Registry URL updated to {} — re-registering", newRegistryUrl);
            }
            if (updateDisplayName) {
                localNodeEndpoint.updateDisplayName(displayName);
                log.info("Display name updated to {}", localNodeEndpoint.displayName());
            }

            log.info("Settings saved to {}", configFile);
            return ResponseEntity.ok("saved");
        } catch (IOException e) {
            log.error("Failed to save settings", e);
            return ResponseEntity.internalServerError().body("failed to write config: " + e.getMessage());
        }
    }

    /**
     * Takes the display name that the user provided and trims it.
     * @param displayName the display name that the user provided through the web interface
     * @return the trimmed display name or null if the trimmed name is blank
     */
    private static String normalizedDisplayName(String displayName) {
        if (displayName == null) {
            return null;
        }
        String trimmed = displayName.strip();
        return trimmed.isBlank() ? null : trimmed;
    }

    public record SettingsRequest(String registryUrl, String nodeInterface, String displayName, int serverPort) {}
}
