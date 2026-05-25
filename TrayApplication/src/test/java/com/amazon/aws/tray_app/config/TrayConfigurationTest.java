package com.amazon.aws.tray_app.config;

import dorkbox.systemTray.SystemTray;
import org.junit.jupiter.api.Test;
import org.mockito.MockedStatic;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

public class TrayConfigurationTest {

    private final TrayConfiguration trayConfiguration = new TrayConfiguration();

    @Test
    void whenSystemTrayIsSupported_theSystemTrayInstanceIsReturned() {
        SystemTray mockTray = mock(SystemTray.class);

        try(MockedStatic<SystemTray> mockedStatic = mockStatic(SystemTray.class)) {
            mockedStatic.when(SystemTray::get).thenReturn(mockTray);

            SystemTray result = trayConfiguration.systemTray();

            assertEquals(mockTray, result);
        }
    }

    @Test
    void whenSystemTrayIsNotSupported_illegalStateExceptionIsThrown() {
        try(MockedStatic<SystemTray> tray = mockStatic(SystemTray.class)) {
            tray.when(SystemTray::get).thenReturn(null);

            assertThrows(IllegalStateException.class, trayConfiguration::systemTray);
        }
    }
}
