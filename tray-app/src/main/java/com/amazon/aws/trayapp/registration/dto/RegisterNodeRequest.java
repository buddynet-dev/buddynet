package com.amazon.aws.trayapp.registration.dto;

import java.util.UUID;

public record RegisterNodeRequest(UUID nodeId, String displayName, String ip, int port) {}
