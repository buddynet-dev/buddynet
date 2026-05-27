package com.amazon.aws.tray_app.tray;

import com.amazon.aws.tray_app.config.PortSelector;
import com.amazon.aws.tray_app.config.TrayProperties;
import dorkbox.systemTray.Checkbox;
import dorkbox.systemTray.Menu;
import dorkbox.systemTray.SystemTray;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InOrder;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.context.ConfigurableApplicationContext;
import wiremock.org.apache.hc.core5.net.Ports;

import java.io.InputStream;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class TrayManagerTest {

    @Mock private ConfigurableApplicationContext context;
    @Mock private SystemTray systemTray;
    @Mock private Menu menu;
    @Mock private PortSelector portSelector;

    private TrayProperties trayProperties;
    private TrayManager trayManager;

    @BeforeEach
    void setUp() {
        trayProperties = new TrayProperties();
        trayManager = new TrayManager(context, trayProperties, systemTray, portSelector);
    }

    // -------------------------------------------------------------------------
    // Constructor
    // -------------------------------------------------------------------------

    // Although this should never happen with TrayConfiguration already handling this case,
    // it is worth keeping since the app should never initialize if system tray is not supported.
    @Test
    void constructor_throwsIllegalStateException_whenSystemTrayIsNull() {
        assertThrows(IllegalStateException.class,
                () -> new TrayManager(context, trayProperties, null, portSelector));
    }

    // -------------------------------------------------------------------------
    // initialize()
    // -------------------------------------------------------------------------

    @Test
    void initialize_isIdempotent_doesNotReinitializeOnSubsequentCalls() {
        when(systemTray.getMenu()).thenReturn(menu);

        trayManager.initialize();
        trayManager.initialize();

        verify(systemTray, times(1)).setImage(any(InputStream.class));
    }

    @Test
    void initialize_callsShutdown_whenCreateTrayIconFails() {
        doThrow(new RuntimeException("Native Failure")).when(systemTray).setImage(any(InputStream.class));

        trayManager.initialize();

        verify(systemTray).shutdown();
    }

    // -------------------------------------------------------------------------
    // createTrayIcon()
    // -------------------------------------------------------------------------

    @Test
    void createTrayIcon_setsImageOnSystemTray() {
        when(systemTray.getMenu()).thenReturn(menu);

        trayManager.createTrayIcon();

        verify(systemTray).setImage(any(InputStream.class));
    }

    @Test
    void createTrayIcon_setsTooltipOnSystemTray() {
        when(systemTray.getMenu()).thenReturn(menu);

        trayManager.createTrayIcon();

        verify(systemTray).setTooltip(any());
    }

    @Test
    void createTrayIcon_callsShutdown_onIllegalStateException() {
        doThrow(new IllegalStateException("icon missing")).when(systemTray).setImage(any(InputStream.class));

        trayManager.createTrayIcon();

        verify(systemTray).shutdown();
    }

    @Test
    void createTrayIcon_callsShutdown_onRuntimeException() {
        doThrow(new RuntimeException("native failure")).when(systemTray).setImage(any(InputStream.class));

        trayManager.createTrayIcon();

        verify(systemTray).shutdown();
    }

    // -------------------------------------------------------------------------
    // buildMenu() — only the Exit handler has behavior worth testing right now
    // -------------------------------------------------------------------------

    @Test
    void onExitClicked_callsShutdown() {
        trayManager.onExitClicked();

        verify(systemTray).shutdown();
    }

    // -------------------------------------------------------------------------
    // shutdown()
    // -------------------------------------------------------------------------

    @Test
    void shutdown_shutsDownSystemTray() {
        trayManager.shutdown();

        verify(systemTray).shutdown();
    }

    @Test
    void shutdown_closesSpringContext() {
        trayManager.shutdown();

        verify(context, timeout(500)).close();
    }

    @Test
    void onCheckboxClicked_togglesCorrectlyAcrossMultipleClicks() {
        trayManager.toggleCheckbox = mock(Checkbox.class);
        trayManager.nodeEnabled = true;

        trayManager.onCheckboxClicked();
        trayManager.onCheckboxClicked();
        trayManager.onCheckboxClicked();

        InOrder inOrder = inOrder(trayManager.toggleCheckbox);
        inOrder.verify(trayManager.toggleCheckbox).setText("Node: OFF");
        inOrder.verify(trayManager.toggleCheckbox).setText("Node: ON");
        inOrder.verify(trayManager.toggleCheckbox).setText("Node: OFF");
    }

    @Test
    void onSubmitJobClicked_firstCall_setsBrowserOpenedFlag() {
        trayManager.browserOpened = false;

        trayManager.onSubmitJobClicked();

        assertTrue(trayManager.browserOpened);
    }

    @Test
    void onSubmitJobClicked_subsequentCalls_browserOpenedOnlyOnce() {
        TrayManager spyManager = spy(trayManager);
        spyManager.browserOpened = false;

        spyManager.onSubmitJobClicked();
        spyManager.onSubmitJobClicked();

        verify(spyManager, times(1)).openBrowser(anyString());
    }


}