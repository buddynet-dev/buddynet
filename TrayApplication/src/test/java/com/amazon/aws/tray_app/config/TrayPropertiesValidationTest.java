package com.amazon.aws.tray_app.config;

import org.junit.jupiter.api.Test;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Configuration;

import static org.assertj.core.api.Assertions.assertThat;

class TrayPropertiesValidationTest {

    private final ApplicationContextRunner contextRunner = new ApplicationContextRunner()
            .withUserConfiguration(TestConfiguration.class); //creates a test configuration class to run the tests on

    @Configuration
    @EnableConfigurationProperties(TrayProperties.class)
    static class TestConfiguration {
    }

    @Test
    void shouldFailValidationWhenIconPathIsBlank() {
        contextRunner
                .withPropertyValues("tray.icon-path=", "tray.frontend-url=http://localhost:5173")
                .run(context -> {
                    assertThat(context).hasFailed();
                    assertThat(context.getStartupFailure()).rootCause()
                            .hasMessageContaining("Icon path must not be blank");
                });
    }

    @Test
    void shouldFailValidationWhenFrontendUrlIsBlank() {
        contextRunner
                .withPropertyValues("tray.icon-path=/icons/icon_green.png", "tray.frontend-url=")
                .run(context -> {
                    assertThat(context).hasFailed();
                    assertThat(context.getStartupFailure()).rootCause()
                            .hasMessageContaining("Frontend URL must not be blank");
                });
    }

    @Test
    void shouldPassValidationWithValidProperties() {
        contextRunner
                .withPropertyValues(
                        "tray.icon-path=/icons/icon_green.png",
                        "tray.frontend-url=http://localhost:5173"
                )
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    TrayProperties props = context.getBean(TrayProperties.class);
                    assertThat(props.getIconPath()).isEqualTo("/icons/icon_green.png");
                    assertThat(props.getFrontendUrl()).isEqualTo("http://localhost:5173");
                });
    }

    @Test
    void shouldUseDefaultValuesWhenPropertiesNotSet() {
        contextRunner
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    TrayProperties props = context.getBean(TrayProperties.class);
                    assertThat(props.getIconPath()).isEqualTo("/icons/icon_green.png");
                    assertThat(props.getFrontendUrl()).isEqualTo("http://localhost:5173");
                });
    }
}
