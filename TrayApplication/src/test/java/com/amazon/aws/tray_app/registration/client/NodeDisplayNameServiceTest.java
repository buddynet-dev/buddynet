package com.amazon.aws.tray_app.registration.client;

import org.junit.jupiter.api.Test;

import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

class NodeDisplayNameServiceTest {

    private static final UUID NODE_ID = UUID.fromString("8f3a2c1d-9a7e-4c21-b012-6fd8a1d7e921");

    @Test
    void configuredDisplayNameWinsAndIsTrimmed() {
        String displayName = NodeDisplayNameService.resolveDisplayName(NODE_ID, "  Ali's Laptop  ");

        assertThat(displayName).isEqualTo("Ali's Laptop");
    }

    @Test
    void blankDisplayNameFallsBackToDeterministicGeneratedName() {
        String first = NodeDisplayNameService.resolveDisplayName(NODE_ID, "");
        String second = NodeDisplayNameService.resolveDisplayName(NODE_ID, "   ");

        assertThat(first).isEqualTo(second);
        assertThat(first).contains(" ");
    }
}
