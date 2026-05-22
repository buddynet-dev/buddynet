package com.amazon.aws.tray_app.config;

import dorkbox.systemTray.SystemTray;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.awt.*;

@Configuration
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
        SystemTray systray = SystemTray.get();
        if(systray == null) {
            throw new IllegalStateException("The application is not supported in this platform.");
        }
        return systray;
    }
}
