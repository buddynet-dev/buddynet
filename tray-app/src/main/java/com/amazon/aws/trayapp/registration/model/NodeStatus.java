package com.amazon.aws.trayapp.registration.model;

import java.time.Instant;
import java.util.UUID;

public record NodeStatus(
        UUID nodeId,
        String displayName,
        String ip,
        int port,
        LifecycleState lifecycleState,
        Instant registeredAt
) {}
