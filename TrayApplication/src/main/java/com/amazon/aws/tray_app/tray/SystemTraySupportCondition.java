package com.amazon.aws.tray_app.tray;

import dorkbox.systemTray.SystemTray;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.annotation.Condition;
import org.springframework.context.annotation.ConditionContext;
import org.springframework.core.type.AnnotatedTypeMetadata;

import java.awt.GraphicsEnvironment;

/**
 * Gates both {@link com.amazon.aws.tray_app.config.TrayConfiguration} (the
 * {@code SystemTray} bean) and {@link TrayManager} on whether a system tray
 * is actually available - not just on the {@code tray.enabled} property.
 *
 * <p>{@code SystemTray.get()} can fail for reasons that have nothing to do
 * with whether the platform "supports" a tray: a headless environment, or -
 * confirmed independently - a broken native-library lookup when this app
 * runs from a repackaged Spring Boot jar rather than a flat classpath. Either
 * way, that failure used to be fatal to the entire application context (web
 * server, worker, everything) because {@link TrayManager} required a
 * {@code SystemTray} bean via constructor injection with no fallback. Gating
 * both beans on the same up-front check means the rest of the app starts
 * normally without a tray icon instead of refusing to start at all.
 */
public class SystemTraySupportCondition implements Condition {

    private static final Logger logger = LoggerFactory.getLogger(SystemTraySupportCondition.class);

    @Override
    public boolean matches(ConditionContext context, AnnotatedTypeMetadata metadata) {
        boolean trayEnabled = context.getEnvironment().getProperty("tray.enabled", Boolean.class, true);
        if (!trayEnabled) {
            return false;
        }

        boolean isLinux = System.getProperty("os.name", "").toLowerCase().contains("linux");

        try {
            if (isLinux) {
                // Dorkbox auto-detect often picks GtkStatusIcon, which does not
                // work on modern KDE and other non-GNOME desktops.
                SystemTray.FORCE_TRAY_TYPE = SystemTray.TrayType.AppIndicator;
            }
            SystemTray tray = SystemTray.get();
            if (tray == null) {
                logUnavailable(isLinux, null);
            }
            return tray != null;
        } catch (Throwable t) {
            logUnavailable(isLinux, t);
            return false;
        }
    }

    /**
     * Dorkbox's own "headless environment" message is just
     * {@code java.awt.GraphicsEnvironment.isHeadless()} (confirmed by
     * disassembling its bytecode) - it gives no detail on *why* that's true,
     * which matters because "true" doesn't always mean what it says. Logging
     * the env vars alongside it distinguishes a genuinely display-less
     * session (server, CI) from one that has a display the JVM still
     * couldn't reach - the latter is most often a sandboxed launcher (snap/
     * flatpak IDEs are the common case on Linux) not bind-mounting the real
     * X11/Wayland socket into the child process, even though it still
     * inherits the DISPLAY/WAYLAND_DISPLAY environment variable as a string.
     */
    private void logUnavailable(boolean isLinux, Throwable cause) {
        boolean jvmHeadless = GraphicsEnvironment.isHeadless();
        String display = System.getenv("DISPLAY");
        String waylandDisplay = System.getenv("WAYLAND_DISPLAY");
        String sessionType = System.getenv("XDG_SESSION_TYPE");

        if (cause != null) {
            logger.warn("System tray is not available ({}); continuing without a tray icon.", cause.getMessage());
        } else {
            logger.warn("System tray is not available (SystemTray.get() returned null); continuing without a tray icon.");
        }
        logger.warn("Tray diagnostics: os.name={}, GraphicsEnvironment.isHeadless()={}, DISPLAY={}, WAYLAND_DISPLAY={}, XDG_SESSION_TYPE={}",
                System.getProperty("os.name"), jvmHeadless, display, waylandDisplay, sessionType);

        if (isLinux && jvmHeadless && (notBlank(display) || notBlank(waylandDisplay))) {
            logger.warn("DISPLAY/WAYLAND_DISPLAY are set but the JVM still reports headless=true - "
                    + "this usually means the process can't actually reach that display socket, not that "
                    + "there is no display. Common cause: this JVM was launched from inside a sandboxed "
                    + "app (snap/flatpak - many Linux IDEs ship this way) that doesn't bind-mount the host's "
                    + "X11/Wayland socket into child processes. Try running the same command from a plain "
                    + "system terminal instead of an IDE's integrated terminal to confirm.");
        }
    }

    private static boolean notBlank(String s) {
        return s != null && !s.isBlank();
    }
}
