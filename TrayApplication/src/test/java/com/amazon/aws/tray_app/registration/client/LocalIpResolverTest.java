package com.amazon.aws.tray_app.registration.client;

import com.amazon.aws.tray_app.config.NetworkInterfaceInfo;
import com.amazon.aws.tray_app.config.NetworkInterfaceService;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class LocalIpResolverTest {

    @Test
    void resolve_configuredInterface_returnsCurrentIpForThatInterface() {
        NetworkInterfaceService networkInterfaceService = mock(NetworkInterfaceService.class);
        when(networkInterfaceService.resolveIpv4Address("en0")).thenReturn(Optional.of("10.0.0.42"));
        LocalIpResolver resolver = new LocalIpResolver("en0", networkInterfaceService);

        String resolved = resolver.resolve();

        assertThat(resolved).isEqualTo("10.0.0.42");
    }

    @Test
    void resolve_missingConfiguredInterface_fallsBackToAutoDetectedInterface() {
        NetworkInterfaceService networkInterfaceService = mock(NetworkInterfaceService.class);
        when(networkInterfaceService.resolveIpv4Address("en0")).thenReturn(Optional.empty());
        when(networkInterfaceService.listIpv4Interfaces()).thenReturn(List.of(
                new NetworkInterfaceInfo("eth0", "Ethernet", "10.0.0.9")
        ));
        LocalIpResolver resolver = new LocalIpResolver("en0", networkInterfaceService);

        String resolved = resolver.resolve();

        assertThat(resolved).isEqualTo("10.0.0.9");
    }

    @Test
    void resolve_blankConfig_usesFirstAvailableInterfaceIp() {
        NetworkInterfaceService networkInterfaceService = mock(NetworkInterfaceService.class);
        when(networkInterfaceService.listIpv4Interfaces()).thenReturn(List.of(
                new NetworkInterfaceInfo("en0", "Wi-Fi", "10.0.0.7")
        ));
        LocalIpResolver resolver = new LocalIpResolver("", networkInterfaceService);

        String resolved = resolver.resolve();

        assertThat(resolved).isEqualTo("10.0.0.7");
    }

    @Test
    void resolve_blankConfig_fallsBackTo127WhenNoInterfaceIsAvailable() {
        NetworkInterfaceService networkInterfaceService = mock(NetworkInterfaceService.class);
        when(networkInterfaceService.listIpv4Interfaces()).thenReturn(List.of());
        LocalIpResolver resolver = new LocalIpResolver("", networkInterfaceService);

        String resolved = resolver.resolve();

        assertThat(resolved).isEqualTo("127.0.0.1");
    }
}
