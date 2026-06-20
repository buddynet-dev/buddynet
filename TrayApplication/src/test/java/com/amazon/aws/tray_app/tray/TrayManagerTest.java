package com.amazon.aws.tray_app.tray;

import com.amazon.aws.tray_app.config.PortSelector;
import com.amazon.aws.tray_app.worker.WorkerService;
import com.amazon.aws.tray_app.worker.status.WorkerState;
import com.amazon.aws.tray_app.worker.status.WorkerStatus;
import dorkbox.systemTray.Menu;
import dorkbox.systemTray.MenuItem;
import dorkbox.systemTray.SystemTray;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.context.ConfigurableApplicationContext;

import java.io.InputStream;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class TrayManagerTest {

    @Mock private ConfigurableApplicationContext context;
    @Mock private SystemTray systemTray;
    @Mock private Menu menu;
    @Mock private PortSelector portSelector;
    @Mock private WorkerService workerService;
    @Mock private TrayStateResolver stateResolver;

    private TrayManager trayManager;
    private AtomicInteger exitCode;

    @BeforeEach
    void setUp() {
        lenient().when(workerService.status()).thenReturn(workerStatus(true));
        lenient().when(stateResolver.state()).thenReturn(TrayState.WORKER_ON);
        lenient().when(stateResolver.progress()).thenReturn(0f);
        lenient().when(stateResolver.statusText()).thenReturn("Active");
        exitCode = new AtomicInteger(Integer.MIN_VALUE);
        trayManager = new TrayManager(context, systemTray, portSelector, workerService, stateResolver, exitCode::set);
    }

    // -------------------------------------------------------------------------
    // Constructor
    // -------------------------------------------------------------------------

    @Test
    void constructor_throwsIllegalStateException_whenSystemTrayIsNull() {
        assertThrows(IllegalStateException.class,
                () -> new TrayManager(context, null, portSelector, workerService, stateResolver));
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

        verify(systemTray, timeout(500)).shutdown();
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

        verify(systemTray).setTooltip("BuddyNet");
    }

    @Test
    void createTrayIcon_callsShutdown_onIllegalStateException() {
        doThrow(new IllegalStateException("icon missing")).when(systemTray).setImage(any(InputStream.class));

        trayManager.createTrayIcon();

        verify(systemTray, timeout(500)).shutdown();
    }

    @Test
    void createTrayIcon_callsShutdown_onRuntimeException() {
        doThrow(new RuntimeException("native failure")).when(systemTray).setImage(any(InputStream.class));

        trayManager.createTrayIcon();

        verify(systemTray, timeout(500)).shutdown();
    }

    // -------------------------------------------------------------------------
    // Worker toggle
    // -------------------------------------------------------------------------

    @Test
    void onWorkerToggleClicked_disablesWorkerWhenCurrentlyEnabled() {
        trayManager.workerMenuItem = mock(MenuItem.class);
        when(workerService.status()).thenReturn(workerStatus(true));

        trayManager.onWorkerToggleClicked();

        verify(workerService).setWorkerEnabled(false);
        verify(trayManager.workerMenuItem).setText("Resume Worker");
    }

    @Test
    void onWorkerToggleClicked_enablesWorkerWhenCurrentlyDisabled() {
        trayManager.workerMenuItem = mock(MenuItem.class);
        when(workerService.status()).thenReturn(workerStatus(false));

        trayManager.onWorkerToggleClicked();

        verify(workerService).setWorkerEnabled(true);
        verify(trayManager.workerMenuItem).setText("Pause Worker");
    }

    @Test
    void syncMenuItems_updatesMenuWhenStatusChanges() {
        trayManager.workerMenuItem = mock(MenuItem.class);
        trayManager.statusMenuItem = mock(MenuItem.class);
        trayManager.initialized = true;
        when(stateResolver.state()).thenReturn(TrayState.WORKER_OFF);
        when(stateResolver.statusText()).thenReturn("Idle");
        when(workerService.status()).thenReturn(workerStatus(false));

        trayManager.syncMenuItems();

        verify(trayManager.statusMenuItem).setText("Idle");
        verify(trayManager.workerMenuItem).setText("Resume Worker");
    }

    // -------------------------------------------------------------------------
    // Exit / shutdown
    // -------------------------------------------------------------------------

    @Test
    void onExitClicked_callsShutdown() {
        trayManager.onExitClicked();

        verify(systemTray, timeout(500)).shutdown();
    }

    @Test
    void shutdown_shutsDownSystemTray() {
        trayManager.shutdown();

        verify(systemTray, timeout(500)).shutdown();
    }

    @Test
    void shutdown_closesSpringContext() {
        trayManager.shutdown();

        verify(context, timeout(500)).close();
    }

    @Test
    void shutdown_stopsWorkerBeforeClosingContextAndExits() throws InterruptedException {
        trayManager.shutdown();

        verify(workerService, timeout(500)).stopAndAwait(any());
        verify(context, timeout(500)).close();
        verify(systemTray, timeout(500)).shutdown();
        assertEquals(0, exitCode.get());
    }

    // -------------------------------------------------------------------------
    // Open Dashboard
    // -------------------------------------------------------------------------

    @Test
    void onOpenDashboardClicked_opensBrowserWithCorrectPort() {
        when(portSelector.getAvailablePort()).thenReturn(8080);
        TrayManager spyManager = spy(trayManager);
        doNothing().when(spyManager).openBrowser(anyString());

        spyManager.onOpenDashboardClicked();

        verify(spyManager).openBrowser("http://localhost:8080");
    }

    private WorkerStatus workerStatus(boolean enabled) {
        return new WorkerStatus(enabled, WorkerState.IDLE, null, null, null, null);
    }
}
