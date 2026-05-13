package com.amazon.aws.tray_app.util;

import org.junit.jupiter.api.Test;
import java.awt.*;

import static org.junit.jupiter.api.Assertions.*;

class IconResourceLoaderTest {

    @Test
    void testLoadIconSuccess() {
        Image icon = IconResourceLoader.loadIcon("/icons/tray-icon.png");

        assertNotNull(icon, "Icon should not be null");
        assertTrue(icon.getWidth(null) > 0, "Icon width should be greater than 0");
        assertTrue(icon.getHeight(null) > 0, "Icon height should be greater than 0");
    }

    @Test
    void testLoadIconFallbackToStub() {
        Image icon = IconResourceLoader.loadIcon("/icons/thereisnosuchfile.png");

        assertNotNull(icon, "Icon should not be null. Stub icon needs to be created");
    }


    @Test
    void testLoadIconWithNullPath() {
        Image icon = IconResourceLoader.loadIcon(null);

        assertNotNull(icon, "Icon should not be null even with null path");
    }

    @Test
    void testLoadIconWithEmptyPath() {
        Image icon = IconResourceLoader.loadIcon("");

        assertNotNull(icon, "Icon should not be null even with empty path");
        assertEquals(32, icon.getWidth(null), "Should return stub icon with width 32");
        assertEquals(32, icon.getHeight(null), "Should return stub icon with height 32");
    }
}
