package com.amazon.aws.tray_app.config;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;
import org.springframework.validation.annotation.Validated;

@ConfigurationProperties(prefix = "registry")
@Validated
public record RegistryProperties(
        @NotBlank(message = "Registry URL must not be blank") String url,
        @DefaultValue("1000") @Min(value = 100, message = "Heartbeat interval must be at least 100 ms") @Max(value = 60000, message = "Heartbeat interval must be at most 60000 ms") long heartbeatIntervalMs
) {}
