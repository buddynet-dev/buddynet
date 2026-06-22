package com.amazon.aws.tray_app.registration.client;

import com.amazon.aws.tray_app.config.RegistryProperties;
import com.amazon.aws.tray_app.registration.dto.RegistryStatus;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class RegistryClientStateTest {

    @Test
    void failedHeartbeatKeepsLastSuccessfulHeartbeatTimestamp() {
        RegistryClientState state = createState();
        Instant successfulHeartbeatAt = Instant.now().minusSeconds(10);

        state.markHeartbeatSucceeded(successfulHeartbeatAt);
        state.markHeartbeatFailed();

        RegistryStatus status = state.registryStatus();
        assertThat(status.reachable()).isFalse();
        assertThat(status.lastSuccessfulHeartbeatAt()).isEqualTo(successfulHeartbeatAt);
        assertThat(status.lastFailedCheckAt()).isNotNull();
        assertThat(status.lastFailedCheckAt()).isAfter(successfulHeartbeatAt);
    }

    @Test
    void successfulHeartbeatDoesNotClearLastFailedCheckTimestamp() {
        RegistryClientState state = createState();

        state.markHeartbeatFailed();
        Instant failedCheckAt = state.registryStatus().lastFailedCheckAt();
        Instant successfulHeartbeatAt = failedCheckAt.plusSeconds(5);

        state.markHeartbeatSucceeded(successfulHeartbeatAt);

        RegistryStatus status = state.registryStatus();
        assertThat(status.reachable()).isTrue();
        assertThat(status.lastSuccessfulHeartbeatAt()).isEqualTo(successfulHeartbeatAt);
        assertThat(status.lastFailedCheckAt()).isEqualTo(failedCheckAt);
    }

    private static RegistryClientState createState() {
        NodeIdentityService nodeIdentityService = mock(NodeIdentityService.class);
        when(nodeIdentityService.getNodeId()).thenReturn(UUID.fromString("00000000-0000-0000-0000-000000000001"));

        LocalIpResolver localIpResolver = mock(LocalIpResolver.class);
        when(localIpResolver.resolve()).thenReturn("127.0.0.1");

        NodeDisplayNameService nodeDisplayNameService = mock(NodeDisplayNameService.class);
        when(nodeDisplayNameService.displayName()).thenReturn("Blue Harbor");

        LocalNodeEndpoint localNodeEndpoint = new LocalNodeEndpoint(
                nodeIdentityService,
                nodeDisplayNameService,
                localIpResolver);
        return new RegistryClientState(
                new RegistryProperties("http://registry-host:8761/", 1000),
                localNodeEndpoint);
    }
}
