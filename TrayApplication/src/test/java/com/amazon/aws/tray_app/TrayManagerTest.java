package com.amazon.aws.tray_app;

import com.amazon.aws.tray_app.config.TrayProperties;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.MockedStatic;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.context.ConfigurableApplicationContext;

import javax.swing.*;
import java.awt.*;
import java.lang.reflect.Field;
import java.lang.reflect.Method;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class TrayManagerTest {

    @Mock
    private ConfigurableApplicationContext context;

    private TrayProperties trayProperties;
    private TrayManager trayManager;

    @BeforeEach
    void setUp() {
        trayProperties = new TrayProperties();
        trayProperties.setIconPath("/icons/tray-icon.png");
        trayProperties.setFrontendUrl("http://localhost:5173");
        trayManager = new TrayManager(context, trayProperties);
    }

    /**
     * initialize() must not throw or crash in environments that do not support system trays.
     * If it did, this would fail in CI nevertheless.
     */
    @Test
    void initialize_doesNotThrowWhenSystemTrayIsNotSupported() {
        try(MockedStatic<SystemTray> mockedTray = mockStatic(SystemTray.class)) {
            mockedTray.when(SystemTray::isSupported).thenReturn(false);

            assertDoesNotThrow(() -> trayManager.initialize());
        }
    }

    @Test
    void initialize_isIdempotentInHeadlessEnvironment() {
        try(MockedStatic<SystemTray> mockedTray = mockStatic(SystemTray.class)) {
            mockedTray.when(SystemTray::isSupported).thenReturn(false);

            assertDoesNotThrow(() -> {
                trayManager.initialize();
                trayManager.initialize();
            });
        }
    }

    private PopupMenu invokeCreatePopupMenu() throws Exception {
        Method m = TrayManager.class.getDeclaredMethod("createPopupMenu");
        m.setAccessible(true);
        return (PopupMenu) m.invoke(trayManager);
    }

    /** Collect all MenuItems from a PopupMenu into a list for easy filtering. */
    private java.util.List<MenuItem> allItems(PopupMenu menu) {
        java.util.List<MenuItem> items = new java.util.ArrayList<>();
        for (int i = 0; i < menu.getItemCount(); i++) {
            items.add(menu.getItem(i));
        }
        return items;
    }

    @Test
    void createPopupMenu_containsAtLeastOneCheckboxMenuItemAsToggle() throws Exception {
        PopupMenu menu = invokeCreatePopupMenu();

        boolean hasToggle = allItems(menu).stream()
                .anyMatch(item -> item instanceof CheckboxMenuItem);

        assertTrue(hasToggle, "Menu must contain a CheckboxMenuItem for the node toggle");
    }


    @Test
    void createPopupMenu_containsAnExitItemWithActionListener() throws Exception {
        PopupMenu menu = invokeCreatePopupMenu();

        boolean hasExit = allItems(menu).stream()
                .filter(item -> !(item instanceof CheckboxMenuItem))
                .filter(item -> !"-".equals(item.getLabel()))
                .anyMatch(item -> item.getActionListeners().length > 0
                        && item.getLabel().equalsIgnoreCase("Exit"));

        assertTrue(hasExit, "Menu must contain an Exit item with an ActionListener attached");
    }

    // -------------------------------------------------------------------------
    // shutdown – observable side-effects before System.exit
    //
    // shutdown() spawns a background thread and calls System.exit(0) after
    // context.close().  We CANNOT let System.exit run inside the test JVM.
    //
    // Strategy: make context.close() block indefinitely so System.exit is
    // never reached, then assert on the side-effects that happen BEFORE it.
    //
    // If you want to fully remove the System.exit coupling from production code,
    // inject a Runnable/SystemExitHandler and swap it in tests – that is the
    // cleaner long-term fix.
    // -------------------------------------------------------------------------

    /**
     * Creates a tray manager instance that sleeps for a long period of time when
     * close() is called.
     * This prevents the System.exit(0) call on shutdown() method occurring right after
     * the close() method invocation.
     * Else, the whole app would shut down.
     * @return the blocking tray manager instance
     */
    private TrayManager trayManagerWithBlockingContext() {
        ConfigurableApplicationContext blockingContext = mock(ConfigurableApplicationContext.class);
        lenient().doAnswer(inv -> {
            Thread.sleep(60_000);
            return null;
        }).when(blockingContext).close();

        return new TrayManager(blockingContext, trayProperties);
    }

    @Test
    void shutdown_removesTrayIconFromSystemTray() throws Exception {
        TrayManager tm = trayManagerWithBlockingContext();

        SystemTray mockSystemTray = mock(SystemTray.class);
        TrayIcon mockTrayIcon = mock(TrayIcon.class);

        setField(tm, "systemTray", mockSystemTray);
        setField(tm, "trayIcon", mockTrayIcon);

        invokeShutdown(tm);
        Thread.sleep(150); // let background thread start

        verify(mockSystemTray).remove(mockTrayIcon);
        assertNull(getField(tm, "trayIcon"),
                "trayIcon field must be nullified after removal");
    }

    @Test
    void shutdown_interruptsKeepAliveThread() throws Exception {
        TrayManager tm = trayManagerWithBlockingContext();

        Thread mockThread = mock(Thread.class);
        when(mockThread.isAlive()).thenReturn(true);
        setField(tm, "keepAliveThread", mockThread);

        invokeShutdown(tm);
        Thread.sleep(150);

        verify(mockThread).interrupt();
    }

    @Test
    void shutdown_doesNotInterruptDeadKeepAliveThread() throws Exception {
        TrayManager tm = trayManagerWithBlockingContext();

        Thread mockThread = mock(Thread.class);
        when(mockThread.isAlive()).thenReturn(false);
        setField(tm, "keepAliveThread", mockThread);

        invokeShutdown(tm);
        Thread.sleep(150);

        verify(mockThread, never()).interrupt();
    }

    @Test
    void shutdown_handlesNullSystemTrayGracefully() throws Exception {
        TrayManager tm = trayManagerWithBlockingContext();
        setField(tm, "systemTray", null);
        setField(tm, "trayIcon", null);

        assertDoesNotThrow(() -> invokeShutdown(tm));
    }

    @Test
    void shutdown_handlesNullTrayIconGracefully() throws Exception {
        TrayManager tm = trayManagerWithBlockingContext();

        SystemTray mockSystemTray = mock(SystemTray.class);
        setField(tm, "systemTray", mockSystemTray);
        setField(tm, "trayIcon", null);

        assertDoesNotThrow(() -> invokeShutdown(tm));
        Thread.sleep(100);
        verify(mockSystemTray, never()).remove(any());
    }

    @Test
    void shutdown_handlesNullKeepAliveThreadGracefully() throws Exception {
        TrayManager tm = trayManagerWithBlockingContext();
        setField(tm, "keepAliveThread", null);

        assertDoesNotThrow(() -> invokeShutdown(tm));
    }

    @Test
    void shutdown_closesSpringContext() throws Exception {
        ConfigurableApplicationContext mockCtx = mock(ConfigurableApplicationContext.class);
        doAnswer(inv -> { Thread.sleep(60_000); return null; }).when(mockCtx).close();

        TrayManager tm = new TrayManager(mockCtx, trayProperties);

        invokeShutdown(tm);

        verify(mockCtx, timeout(500)).close();
    }

    private void invokeShutdown(TrayManager tm) throws Exception {
        Method m = TrayManager.class.getDeclaredMethod("shutdown");
        m.setAccessible(true);
        m.invoke(tm);
    }

    private void setField(TrayManager tm, String name, Object value) throws Exception {
        Field f = TrayManager.class.getDeclaredField(name);
        f.setAccessible(true);
        f.set(tm, value);
    }

    private Object getField(TrayManager tm, String name) throws Exception {
        Field f = TrayManager.class.getDeclaredField(name);
        f.setAccessible(true);
        return f.get(tm);
    }
}