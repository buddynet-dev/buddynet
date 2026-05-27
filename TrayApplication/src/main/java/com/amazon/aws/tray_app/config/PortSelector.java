package com.amazon.aws.tray_app.config;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.web.server.ConfigurableWebServerFactory;
import org.springframework.boot.web.server.WebServerFactoryCustomizer;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.net.ServerSocket;

@Component
public class PortSelector implements WebServerFactoryCustomizer<ConfigurableWebServerFactory> {

    private static final Logger log = LoggerFactory.getLogger(PortSelector.class);

    @Value("${node.port:8081}")
    private int basePort;

    @Override
    public void customize(ConfigurableWebServerFactory factory) {
        int port = findAvailablePort();
        if (port != basePort) {
            log.info("Port {} is in use, using {} instead", basePort, port);
        }
        factory.setPort(port);
    }

    private int findAvailablePort() {
        for (int port = basePort; port <= basePort + 20; port++) {
            try (var socket = new ServerSocket(port)) {
                return port;
            } catch (IOException ignored) {
            }
        }
        throw new IllegalStateException("No available port in range " + basePort + "–" + (basePort + 20));
    }
}
