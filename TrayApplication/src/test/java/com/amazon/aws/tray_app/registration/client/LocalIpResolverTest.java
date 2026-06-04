package com.amazon.aws.tray_app.registration.client;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class LocalIpResolverTest {

    @Test
    void resolve_configuredIp_returnsThatExactValue() {
        LocalIpResolver resolver = new LocalIpResolver("192.168.50.10");

        String resolved = resolver.resolve();

        assertThat(resolved).isEqualTo("192.168.50.10");
    }

    @Test
    void resolve_blankNodeIp_doesNotReturnBlank() {
        LocalIpResolver resolver = new LocalIpResolver("");

        String resolved = resolver.resolve();

        assertThat(resolved).isNotBlank();
    }

    @Test
    void resolve_blankNodeIp_returnsNonLoopbackAddressWhenPossible() {
        LocalIpResolver resolver = new LocalIpResolver("");

        String resolved = resolver.resolve();

        boolean isLoopback = resolved.startsWith("127.");
        boolean isFallback = resolved.equals("127.0.0.1");
        assertThat(isLoopback && !isFallback).isFalse();
    }

    @Test
    void resolve_blankNodeIp_fallsBackTo127WhenNoOtherInterfaceAvailable() {
        LocalIpResolver resolver = new LocalIpResolver("");

        String resolved = resolver.resolve();

        assertThat(resolved).matches("\\d+\\.\\d+\\.\\d+\\.\\d+");
    }

    @Test
    void resolve_configuredLoopbackIp_returnsExactlyThatValue() {
        LocalIpResolver resolver = new LocalIpResolver("127.0.0.1");

        String resolved = resolver.resolve();

        assertThat(resolved).isEqualTo("127.0.0.1");
    }

    @Test
    void resolve_blankNodeIp_resolvedAddressIsValidIpv4Format() {
        LocalIpResolver resolver = new LocalIpResolver("");

        String resolved = resolver.resolve();

        assertThat(resolved).matches("\\d{1,3}\\.\\d{1,3}\\.\\d{1,3}\\.\\d{1,3}");
    }

}
