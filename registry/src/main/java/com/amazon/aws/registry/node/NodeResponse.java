package com.amazon.aws.registry.node;

import java.util.UUID;

public record NodeResponse(UUID nodeId, String ip, int port) {
    
}