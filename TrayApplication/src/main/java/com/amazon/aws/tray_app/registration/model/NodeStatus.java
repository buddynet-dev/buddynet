package com.amazon.aws.tray_app.registration.model;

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
