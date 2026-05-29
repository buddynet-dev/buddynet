package com.amazon.aws.tray_app.config;

import org.junit.jupiter.api.Test;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Configuration;

import static org.assertj.core.api.Assertions.assertThat;

class RegistryPropertiesValidationTest {

    private final ApplicationContextRunner contextRunner = new ApplicationContextRunner()
            .withUserConfiguration(TestConfiguration.class);

    @Configuration
    @EnableConfigurationProperties(RegistryProperties.class)
    static class TestConfiguration {
    }

    @Test
    void shouldFailWhenRegistryUrlIsBlank() {
        contextRunner
                .withPropertyValues("registry.url=")
                .run(context -> {
                    assertThat(context).hasFailed();
                    assertThat(context.getStartupFailure()).rootCause()
                            .hasMessageContaining("Registry URL must not be blank");
                });
    }

    @Test
    void shouldFailWhenRegistryUrlIsAbsent() {
        contextRunner
                .run(context -> {
                    assertThat(context).hasFailed();
                    assertThat(context.getStartupFailure()).rootCause()
                            .hasMessageContaining("Registry URL must not be blank");
                });
    }

    @Test
    void shouldFailWhenHeartbeatIntervalMsIsBelowMinimum() {
        contextRunner
                .withPropertyValues("registry.url=http://localhost:8080", "registry.heartbeat-interval-ms=99")
                .run(context -> {
                    assertThat(context).hasFailed();
                    assertThat(context.getStartupFailure()).rootCause()
                            .hasMessageContaining("Heartbeat interval must be at least 100 ms");
                });
    }

    @Test
    void shouldPassWithValidProperties() {
        contextRunner
                .withPropertyValues("registry.url=http://localhost:8080")
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    RegistryProperties props = context.getBean(RegistryProperties.class);
                    assertThat(props.url()).isEqualTo("http://localhost:8080");
                    assertThat(props.heartbeatIntervalMs()).isEqualTo(1000);
                });
    }

    @Test
    void shouldUseDefaultHeartbeatIntervalWhenNotSet() {
        contextRunner
                .withPropertyValues("registry.url=http://localhost:8080")
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    RegistryProperties props = context.getBean(RegistryProperties.class);
                    assertThat(props.heartbeatIntervalMs()).isEqualTo(1000);
                });
    }

}
