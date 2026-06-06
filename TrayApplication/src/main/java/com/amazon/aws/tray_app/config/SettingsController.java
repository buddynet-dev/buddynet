package com.amazon.aws.tray_app.config;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.io.IOException;
import java.net.Inet4Address;
import java.net.NetworkInterface;
import java.net.SocketException;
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
    private static final Path CONFIG_FILE = Path.of(
            System.getProperty("user.home"), ".config", "tray-app", "application.properties");

    private final String currentRegistryUrl;
    private final String currentNodeIp;
    private final int currentServerPort;

    public SettingsController(
            RegistryProperties registryProperties,
            @Value("${node.ip:}") String nodeIp,
            @Value("${server.port:8080}") int serverPort,
            @Value("${local.server.port:#{null}}") Integer localServerPort) {
        this.currentRegistryUrl = registryProperties.url();
        this.currentNodeIp = nodeIp;
        this.currentServerPort = localServerPort != null ? localServerPort : serverPort;
    }

    /**
     * Returns the current runtime settings (sourced from the config file + defaults).
     */
    @GetMapping
    public Map<String, Object> getSettings() {
        return Map.of(
                "registryUrl", currentRegistryUrl,
                "nodeIp", currentNodeIp,
                "serverPort", currentServerPort
        );
    }

    /**
     * Returns available network interfaces with their IPv4 addresses.
     */
    @GetMapping("/interfaces")
    public List<Map<String, String>> getInterfaces() {
        List<Map<String, String>> result = new ArrayList<>();
        try {
            for (NetworkInterface iface : Collections.list(NetworkInterface.getNetworkInterfaces())) {
                if (iface.isLoopback() || !iface.isUp()) continue;
                for (var addr : Collections.list(iface.getInetAddresses())) {
                    if (addr instanceof Inet4Address) {
                        result.add(Map.of(
                                "name", iface.getDisplayName() != null ? iface.getDisplayName() : iface.getName(),
                                "ip", addr.getHostAddress()
                        ));
                    }
                }
            }
        } catch (SocketException e) {
            log.warn("Failed to enumerate network interfaces", e);
        }
        return result;
    }

    /**
     * Writes updated settings to the config file.
     * The application needs a restart for changes to take effect.
     */
    @PutMapping
    public ResponseEntity<String> saveSettings(@RequestBody SettingsRequest request) {
        try {
            Files.createDirectories(CONFIG_FILE.getParent());

            // Read existing lines, update known keys, preserve unknown keys
            Map<String, String> props = new LinkedHashMap<>();
            if (Files.exists(CONFIG_FILE)) {
                for (String line : Files.readAllLines(CONFIG_FILE)) {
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
            if (request.nodeIp() != null) {
                if (request.nodeIp().isBlank()) {
                    props.remove("node.ip");
                } else {
                    props.put("node.ip", request.nodeIp());
                }
            }
            if (request.serverPort() > 0) {
                props.put("server.port", String.valueOf(request.serverPort()));
            }

            // Write back
            List<String> lines = new ArrayList<>();
            for (var entry : props.entrySet()) {
                lines.add(entry.getKey() + "=" + entry.getValue());
            }
            Files.writeString(CONFIG_FILE, String.join("\n", lines) + "\n");

            log.info("Settings saved to {}", CONFIG_FILE);
            return ResponseEntity.ok("saved");
        } catch (IOException e) {
            log.error("Failed to save settings", e);
            return ResponseEntity.internalServerError().body("failed to write config: " + e.getMessage());
        }
    }

    public record SettingsRequest(String registryUrl, String nodeIp, int serverPort) {}
}
