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

    /**
     * Loads an icon from the classpath resource path.
     * Falls back to a stub icon if the resource is not found or cannot be loaded.
     *
     * @param path the classpath resource path (e.g., "/icons/icon_green.png")
     * @return the loaded Image, or a stub icon if loading fails
     */
    public static InputStream loadIcon(String path) {
        if (path == null || path.trim().isEmpty()) {
            logger.warn("The icon path passed is invalid. Falling back to stub icon.");
            return getStubIcon();
        }

        InputStream iconStream = IconResourceLoader.class.getResourceAsStream(path);

        if(iconStream == null) {
            logger.warn("The icon resource not found at path: {}, falling back to stub icon", path);
            return getStubIcon();
        }

        logger.info("Successfully loaded icon stream from: {}", path);
        return iconStream;
    }

    /**
     * Returns the stub icon (white square).
     * NOTE: The path to the stub icon is hardcoded.
     * @return the input stream of the stub icon.
     */
    private static InputStream getStubIcon() {
        InputStream is = IconResourceLoader.class.getResourceAsStream("/icons/icon_green.png");

        if (is == null) {
            throw new IllegalStateException("The hardcoded stub icon '/icons/icon_green.png'" +
                    " is missing from the classpath. FIX");
        }

        return is;
    }


}
