package com.amazon.aws.tray_app.util;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import javax.imageio.ImageIO;
import java.awt.*;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.io.InputStream;


public class IconResourceLoader {

    private static final Logger logger = LoggerFactory.getLogger(IconResourceLoader.class);
    private static final int STUB_ICON_SIZE = 32;
    private static final Color STUB_ICON_COLOR = new Color(100, 149, 237); // Cornflower blue

    /**
     * Loads an icon from the classpath resource path.
     * Falls back to a stub icon if the resource is not found or cannot be loaded.
     *
     * @param resourcePath the classpath resource path (e.g., "/icons/tray-icon.png")
     * @return the loaded Image, or a stub icon if loading fails
     */
    public static Image loadIcon(String resourcePath) {
        // Handle null or empty paths
        if (resourcePath == null || resourcePath.trim().isEmpty()) {
            logger.warn("Icon resource path is null or empty. Using stub icon.");
            return createStubIcon();
        }

        try {
            InputStream iconStream = IconResourceLoader.class.getResourceAsStream(resourcePath);

            if (iconStream == null) {
                logger.warn("Icon resource not found at path: {}. Using stub icon.", resourcePath);
                return createStubIcon();
            }

            Image icon = ImageIO.read(iconStream);

            if (icon == null) {
                logger.warn("Failed to read icon from path: {}. Using stub icon.", resourcePath);
                return createStubIcon();
            }

            logger.info("Successfully loaded icon from: {}", resourcePath);
            return icon;

        } catch (IOException e) {
            logger.warn("IOException while loading icon from path: {}. Using stub icon. Error: {}",
                    resourcePath, e.getMessage());
            return createStubIcon();
        }
    }

    /**
     * TEMPORARY: Creates a 32x32 white square for the icon since there is no icon yet.
     *
     * @return a 32x32 BufferedImage with a solid color
     */
    public static Image createStubIcon() {
        BufferedImage stubIcon = new BufferedImage(
                STUB_ICON_SIZE,
                STUB_ICON_SIZE,
                BufferedImage.TYPE_INT_ARGB
        );

        Graphics2D g2d = stubIcon.createGraphics();
        try {
            // Fill with solid color
            g2d.setColor(STUB_ICON_COLOR);
            g2d.fillRect(0, 0, STUB_ICON_SIZE, STUB_ICON_SIZE);

            // Add a simple border for visibility
            g2d.setColor(Color.WHITE);
            g2d.drawRect(0, 0, STUB_ICON_SIZE - 1, STUB_ICON_SIZE - 1);

            logger.debug("Created stub icon ({}x{} px)", STUB_ICON_SIZE, STUB_ICON_SIZE);
        } finally {
            g2d.dispose();
        }

        return stubIcon;
    }
}
