package com.amazon.aws.tray_app.tray;

import javax.imageio.ImageIO;
import java.awt.*;
import java.awt.image.BufferedImage;
import java.io.*;

class TrayIconPainter {

    // Frutiger Aero palette — matches the three icon files
    private static final Color GREEN  = new Color(0x4CAF50);
    private static final Color BLUE   = new Color(0x2196F3);
    private static final Color YELLOW = new Color(0xFFC107);

    // --- Tray icon (uses the user's PNG files) ---

    static InputStream workerOff() {
        return toMemory(load("/icons/icon_green.png"));
    }

    static InputStream workerOn() {
        return toMemory(load("/icons/icon_blue.png"));
    }

    static InputStream source(float progress) {
        InputStream base = load("/icons/icon_yellow.png");
        if (progress <= 0f) return toMemory(base);
        return withProgressBar(base, progress);
    }

    // --- Menu item icons (small generated dots, look sharp at 16–22 px) ---

    static InputStream menuIcon(TrayState state) {
        return switch (state) {
            case WORKER_OFF -> dot(GREEN);
            case WORKER_ON  -> dot(BLUE);
            case SOURCE     -> dot(YELLOW);
        };
    }

    // --- Internals ---

    private static InputStream load(String path) {
        InputStream stream = TrayIconPainter.class.getResourceAsStream(path);
        if (stream == null) throw new IllegalStateException("Icon not found: " + path);
        return stream;
    }

    // Reads an InputStream fully into memory so the classpath resource is released immediately.
    private static InputStream toMemory(InputStream in) {
        try (in) {
            return new ByteArrayInputStream(in.readAllBytes());
        } catch (IOException e) {
            throw new UncheckedIOException("Failed to read icon into memory", e);
        }
    }

    private static InputStream withProgressBar(InputStream iconStream, float progress) {
        try {
            BufferedImage img = ImageIO.read(iconStream);
            Graphics2D g = img.createGraphics();
            g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);

            int w = img.getWidth();
            int h = img.getHeight();
            int barH = Math.max(3, h / 8);
            int barY = h - barH - 1;
            int pad = 2;

            g.setColor(new Color(0, 0, 0, 100));
            g.fillRoundRect(pad, barY, w - pad * 2, barH, 2, 2);

            int fillW = Math.round((w - pad * 2) * Math.min(progress, 1f));
            if (fillW > 0) {
                g.setColor(new Color(255, 255, 255, 220));
                g.fillRoundRect(pad, barY, fillW, barH, 2, 2);
            }

            g.dispose();

            ByteArrayOutputStream baos = new ByteArrayOutputStream();
            ImageIO.write(img, "png", baos);
            return new ByteArrayInputStream(baos.toByteArray());
        } catch (IOException e) {
            throw new UncheckedIOException("Failed to paint progress bar on icon", e);
        }
    }

    // Generates a glossy 22×22 dot — Frutiger Aero aesthetic at menu-item size.
    private static InputStream dot(Color base) {
        int s = 22;
        BufferedImage img = new BufferedImage(s, s, BufferedImage.TYPE_INT_ARGB);
        Graphics2D g = img.createGraphics();
        g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
        g.setRenderingHint(RenderingHints.KEY_RENDERING, RenderingHints.VALUE_RENDER_QUALITY);

        // Shadow ring
        g.setColor(new Color(0, 0, 0, 50));
        g.fillOval(1, 2, s - 2, s - 2);

        // Main body
        g.setColor(base);
        g.fillOval(1, 1, s - 2, s - 2);

        // Inner gradient — lighter centre
        Color lighter = base.brighter();
        g.setColor(new Color(lighter.getRed(), lighter.getGreen(), lighter.getBlue(), 80));
        g.fillOval(4, 4, s - 8, s - 8);

        // Gloss highlight — top-left quarter
        g.setColor(new Color(255, 255, 255, 130));
        g.fillOval(4, 3, (s / 2) - 1, s / 3);

        g.dispose();

        ByteArrayOutputStream baos = new ByteArrayOutputStream();
        try {
            ImageIO.write(img, "png", baos);
        } catch (IOException e) {
            throw new UncheckedIOException("Failed to generate dot icon", e);
        }
        return new ByteArrayInputStream(baos.toByteArray());
    }
}
