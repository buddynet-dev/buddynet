package com.amazon.aws.tray_app.registration.dto;

import java.util.UUID;

public record HeartbeatRequest(UUID nodeId, String ip, int port, boolean hasJob) {}
