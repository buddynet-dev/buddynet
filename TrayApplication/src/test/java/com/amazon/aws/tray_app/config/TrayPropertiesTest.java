package com.amazon.aws.tray_app.config;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.junit.jupiter.SpringExtension;

import static org.junit.jupiter.api.Assertions.*;


@SpringBootTest(classes = TrayProperties.class,
        properties = "spring.main.allow-bean-definition-overriding=true")
@EnableConfigurationProperties(TrayProperties.class)
class TrayPropertiesTest {

    @Autowired
    private TrayProperties trayProperties;

    @Test
    void shouldLoadPropertiesFromApplicationProperties() {
        assertNotNull(trayProperties, "TrayProperties should be autowired");
        assertEquals("/icons/icon_green.png", trayProperties.getIconPath(),
                "Icon path should be loaded from application.properties");
        assertEquals("http://localhost:5173", trayProperties.getFrontendUrl(),
                "Frontend URL should be loaded from application.properties");
    }

    @Test
    void shouldHaveNonBlankIconPath() {
        assertNotNull(trayProperties.getIconPath(), "Icon path should not be null");
        assertFalse(trayProperties.getIconPath().isBlank(), "Icon path should not be blank");
    }

    @Test
    void shouldHaveNonBlankFrontendUrl() {
        assertNotNull(trayProperties.getFrontendUrl(), "Frontend URL should not be null");
        assertFalse(trayProperties.getFrontendUrl().isBlank(), "Frontend URL should not be blank");
    }

    @Test
    void shouldHaveDefaultValues() {
        TrayProperties defaultProps = new TrayProperties();
        assertEquals("/icons/icon_green.png", defaultProps.getIconPath(),
                "Default icon path should be /icons/icon_green.png");
        assertEquals("http://localhost:5173", defaultProps.getFrontendUrl(),
                "Default frontend URL should be http://localhost:5173");
    }
}
