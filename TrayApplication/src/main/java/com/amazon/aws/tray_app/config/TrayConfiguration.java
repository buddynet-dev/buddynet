package com.amazon.aws.tray_app.config;

import dorkbox.systemTray.SystemTray;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
@ConditionalOnProperty(name = "tray.enabled", havingValue = "true", matchIfMissing = true)
public class TrayConfiguration {

    /**
     * Obtains the system tray instance.
     * If the platform does not support system trays, fails fatally.
     * The application cannot be opened if system trays are not supported.
     * @return the platform system tray, if it exists.
     * @throws IllegalStateException if the platform does not support a system tray
     */
    @Bean
    public SystemTray systemTray() {
        // Force AppIndicator on Linux — required for KDE Plasma and other non-GNOME desktops.
        // Dorkbox auto-detect often picks GtkStatusIcon which does not work on modern KDE.
        if (System.getProperty("os.name", "").toLowerCase().contains("linux")) {
            SystemTray.FORCE_TRAY_TYPE = SystemTray.TrayType.AppIndicator;
        }

        SystemTray systray = SystemTray.get();
        if (systray == null) {
            throw new IllegalStateException("The application is not supported in this platform.");
        }
        return systray;
    }
}
