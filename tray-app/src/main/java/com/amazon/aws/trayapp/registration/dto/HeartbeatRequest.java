package com.amazon.aws.trayapp.registration.dto;

import java.util.UUID;

public record HeartbeatRequest(UUID nodeId, String displayName, String ip, int port, boolean hasJob) {}
