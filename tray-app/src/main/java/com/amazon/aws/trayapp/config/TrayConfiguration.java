package com.amazon.aws.trayapp.config;

import com.amazon.aws.trayapp.tray.SystemTraySupportCondition;
import dorkbox.systemTray.SystemTray;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Conditional;
import org.springframework.context.annotation.Configuration;

@Configuration
@Conditional(SystemTraySupportCondition.class)
public class TrayConfiguration {

    /**
     * Obtains the system tray instance. Only registered when
     * {@link SystemTraySupportCondition} has already confirmed a tray is
     * available, so {@link com.amazon.aws.trayapp.tray.TrayManager} - gated
     * by the same condition - never needs to handle a missing tray itself.
     */
    @Bean
    public SystemTray systemTray() {
        return SystemTray.get();
    }
}
