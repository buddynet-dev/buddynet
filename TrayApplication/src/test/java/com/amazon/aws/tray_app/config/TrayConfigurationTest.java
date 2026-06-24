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

    // Whether a tray is actually available is now decided up front by
    // SystemTraySupportCondition (see SystemTraySupportConditionTest) -
    // TrayConfiguration is only ever instantiated by Spring once that
    // condition has already passed, so this bean method itself has nothing
    // left to validate.
}
