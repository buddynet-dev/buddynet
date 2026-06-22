package com.amazon.aws.registry.node.dto;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import java.util.UUID;

public record HeartbeatRequest(
        @NotNull UUID nodeId,
        @Size(max = 64) String displayName,
        @NotBlank String ip,
        @Min(1) @Max(65535) int port,
        boolean hasJob
) {}
