package com.amazon.aws.tray_app.config;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

@ConfigurationProperties(prefix = "node")
public record NodeProperties(
        @DefaultValue("") String nodeInterface,
        @DefaultValue("") String displayName,
        @DefaultValue("8080") int port
) {}
