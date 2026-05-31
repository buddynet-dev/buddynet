package com.amazon.aws.tray_app.registration.dto;

import java.time.Instant;

public record RegistryStatus(boolean reachable, String registryUrl, Instant lastChecked) {}
