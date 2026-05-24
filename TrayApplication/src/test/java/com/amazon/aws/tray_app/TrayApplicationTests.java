package com.amazon.aws.tray_app;

import com.amazon.aws.tray_app.tray.TrayManager;
import dorkbox.systemTray.SystemTray;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

import static org.mockito.Mockito.mock;

@SpringBootTest(
        webEnvironment = SpringBootTest.WebEnvironment.NONE,
        properties = "spring.main.allow-bean-definition-overriding=true")
class TrayApplicationTests {

    @TestConfiguration
    static class TestTrayConfiguration {
        @Bean
        @Primary
        public SystemTray systemTray() {
            return mock(SystemTray.class);
        }
    }

    @MockitoBean
    TrayManager trayManager;

    @Test
    void contextLoads() {
    }
}
