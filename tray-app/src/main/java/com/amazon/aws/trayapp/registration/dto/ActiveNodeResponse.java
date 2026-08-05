package com.amazon.aws.trayapp.registration.dto;

import java.time.Instant;
import java.util.UUID;

public record ActiveNodeResponse(UUID nodeId, String displayName, String ip, int port, Instant lastSeen) {
}
