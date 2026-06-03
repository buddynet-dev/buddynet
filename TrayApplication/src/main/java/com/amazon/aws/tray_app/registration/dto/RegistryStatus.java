package com.amazon.aws.tray_app.registration.dto;

import java.time.Instant;

/**
 * Response body for TrayApplication's local {@code /registry/status} endpoint,
 * consumed by the frontend to show locally cached registry reachability state.
 * This DTO is not part of the remote registry service contract.
 */
public record RegistryStatus(
        boolean reachable,
        String registryUrl,
        Instant lastSuccessfulHeartbeatAt,
        Instant lastFailedCheckAt
) {}
