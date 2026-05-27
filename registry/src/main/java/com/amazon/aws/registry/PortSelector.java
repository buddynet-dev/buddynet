package com.amazon.aws.registry;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.web.server.ConfigurableWebServerFactory;
import org.springframework.boot.web.server.WebServerFactoryCustomizer;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.net.ServerSocket;

@Component
public class PortSelector implements WebServerFactoryCustomizer<ConfigurableWebServerFactory> {

    private static final Logger log = LoggerFactory.getLogger(PortSelector.class);
    private static final int BASE_PORT = 8080;

    @Override
    public void customize(ConfigurableWebServerFactory factory) {
        int port = findAvailablePort();
        if (port != BASE_PORT) {
            log.info("Port {} is in use, using {} instead", BASE_PORT, port);
        }
        factory.setPort(port);
    }

    private int findAvailablePort() {
        for (int port = BASE_PORT; port <= BASE_PORT + 20; port++) {
            try (var socket = new ServerSocket(port)) {
                return port;
            } catch (IOException ignored) {
            }
        }
        throw new IllegalStateException("No available port in range " + BASE_PORT + "–" + (BASE_PORT + 20));
    }
}
