package com.amazon.aws.registry.node;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;

import java.util.UUID;

public record RegisterNodeDTO(
        @NotNull UUID nodeId,
        @NotBlank String ip,
        @Min(1) @Max(65535) int port
) {}