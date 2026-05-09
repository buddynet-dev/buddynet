package com.amazon.aws.registry.node;

import java.time.Instant;
import java.util.UUID;

public record NodeRegisterResponse(boolean registered, boolean alreadyKnown, UUID nodeId, Instant registeredAt) {}