package com.amazon.aws.registry.node.dto;

import java.time.Instant;
import java.util.UUID;

public record RegisterNodeResponse(boolean registered, boolean alreadyKnown, UUID nodeId, Instant registeredAt) {}
