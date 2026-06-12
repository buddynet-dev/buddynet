package com.amazon.aws.tray_app.tray;

import com.amazon.aws.tray_app.config.PortSelector;
import com.amazon.aws.tray_app.config.TrayProperties;
import com.amazon.aws.tray_app.utils.IconResourceLoader;
import com.amazon.aws.tray_app.worker.WorkerService;
import dorkbox.systemTray.*;
import dorkbox.systemTray.Menu;
import dorkbox.systemTray.MenuItem;
import dorkbox.systemTray.SystemTray;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.context.event.EventListener;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.awt.*;
import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.net.URISyntaxException;
import java.util.concurrent.atomic.AtomicReference;

@Component
public class TrayManager {

    private static final Logger logger = LoggerFactory.getLogger(TrayManager.class);

    private final ConfigurableApplicationContext context;
    private final SystemTray systemTray;
    private final PortSelector portSelector;
    private final WorkerService workerService;
    private final TrayStateResolver stateResolver;

    volatile boolean initialized = false;

    MenuItem workerMenuItem;
    MenuItem statusMenuItem;

    // Single snapshot replaces the old volatile display fields.
    private final AtomicReference<TraySnapshot> lastIconSnapshot = new AtomicReference<>();
    private final AtomicReference<TraySnapshot> lastMenuSnapshot = new AtomicReference<>();

    private record TraySnapshot(TrayState state, float progress, String statusText, boolean workerEnabled) {
        boolean iconDiffersFrom(TraySnapshot other) {
            if (other == null) return true;
            if (state != other.state) return true;
            return state == TrayState.SOURCE && Math.abs(progress - other.progress) >= 0.02f;
        }

        boolean menuDiffersFrom(TraySnapshot other) {
            if (other == null) return true;
            return !statusText.equals(other.statusText) || workerEnabled != other.workerEnabled;
        }
    }

    public TrayManager(ConfigurableApplicationContext context,
                       SystemTray systemTray,
                       PortSelector portSelector,
                       WorkerService workerService,
                       TrayStateResolver stateResolver) {
        if (systemTray == null) {
            throw new IllegalStateException("""
                    The application is not supported on this platform.
                    The application requires a system tray and it cannot run without one.
                    """);
        }
        this.context = context;
        this.systemTray = systemTray;
        this.portSelector = portSelector;
        this.workerService = workerService;
        this.stateResolver = stateResolver;
    }

    @EventListener(ApplicationReadyEvent.class)
    public void onApplicationReady() {
        initialize();
    }

    void initialize() {
        if (initialized) return;
        try {
            logger.info("Creating tray icon…");
            createTrayIcon();
            logger.info("System tray initialization successful");
        } catch (Exception e) {
            logger.error("Failed to initialize system tray: {}", e.getMessage(), e);
        }
    }

    void createTrayIcon() {
        try {
            TraySnapshot snap = snapshot();

            systemTray.setImage(iconFor(snap));
            systemTray.setTooltip("BuddyNet");
            buildMenu(systemTray.getMenu(), snap);

            lastIconSnapshot.set(snap);
            lastMenuSnapshot.set(snap);
            initialized = true;

            logger.info("System tray initialized.");
        } catch (IllegalStateException e) {
            logger.error("Failed to add the image icon: {}", e.getMessage());
            shutdown();
        } catch (RuntimeException e) {
            logger.error("Runtime Exception based on user machine's state");
            shutdown();
        }
    }

    void buildMenu(Menu menu, TraySnapshot snap) {
        statusMenuItem = new MenuItem(statusLine(snap));
        statusMenuItem.setImage(TrayIconPainter.menuIcon(snap.state()));
        menu.add(statusMenuItem);

        menu.add(new Separator());

        workerMenuItem = new MenuItem(workerLabel(snap.workerEnabled()), e -> onWorkerToggleClicked());
        workerMenuItem.setImage(TrayIconPainter.menuIcon(snap.workerEnabled() ? TrayState.WORKER_ON : TrayState.WORKER_OFF));
        menu.add(workerMenuItem);

        menu.add(new MenuItem("Open Dashboard", e -> onOpenDashboardClicked()));

        menu.add(new Separator());

        menu.add(new MenuItem("Exit", e -> onExitClicked()));
    }

    void onWorkerToggleClicked() {
        boolean enabled = !workerService.status().enabled();
        workerService.setWorkerEnabled(enabled);
        updateWorkerMenuItem(enabled);
    }

    @Scheduled(fixedDelay = 1000)
    void syncMenuItems() {
        if (!initialized || workerMenuItem == null || statusMenuItem == null) return;

        TraySnapshot snap = snapshot();
        TraySnapshot prev = lastMenuSnapshot.getAndSet(snap);

        if (snap.menuDiffersFrom(prev)) {
            statusMenuItem.setText(statusLine(snap));
            statusMenuItem.setImage(TrayIconPainter.menuIcon(snap.state()));
            updateWorkerMenuItem(snap.workerEnabled());
        }
    }

    @Scheduled(fixedDelay = 500)
    void syncTrayIcon() {
        if (!initialized) return;

        TraySnapshot snap = snapshot();
        TraySnapshot prev = lastIconSnapshot.getAndSet(snap);

        if (snap.iconDiffersFrom(prev)) {
            systemTray.setImage(iconFor(snap));
        }
    }

    private TraySnapshot snapshot() {
        TrayState state = stateResolver.state();
        float progress = state == TrayState.SOURCE ? stateResolver.progress() : 0f;
        return new TraySnapshot(state, progress, stateResolver.statusText(), workerService.status().enabled());
    }

    private String statusLine(TraySnapshot snap) {
        return switch (snap.state()) {
            case WORKER_OFF -> "Idle";
            case WORKER_ON  -> "Active";
            case SOURCE     -> snap.statusText();
        };
    }

    private String workerLabel(boolean enabled) {
        return enabled ? "Pause Worker" : "Resume Worker";
    }

    private void updateWorkerMenuItem(boolean enabled) {
        workerMenuItem.setText(workerLabel(enabled));
        workerMenuItem.setImage(TrayIconPainter.menuIcon(enabled ? TrayState.WORKER_ON : TrayState.WORKER_OFF));
    }

    private InputStream iconFor(TraySnapshot snap) {
        return switch (snap.state()) {
            case WORKER_OFF -> TrayIconPainter.workerOff();
            case WORKER_ON  -> TrayIconPainter.workerOn();
            case SOURCE     -> TrayIconPainter.source(snap.progress());
        };
    }

    void onOpenDashboardClicked() {
        openBrowser("http://localhost:" + portSelector.getAvailablePort());
    }

    void openBrowser(String url) {
        // Try xdg-open first (works on KDE, GNOME, etc.)
        try {
            new ProcessBuilder("xdg-open", url).start();
            return;
        } catch (IOException e) {
            logger.warn("xdg-open failed, falling back to AWT Desktop: {}", e.getMessage());
        }
        // Fallback to AWT Desktop
        try {
            if (Desktop.isDesktopSupported()) {
                Desktop.getDesktop().browse(new URI(url));
            }
        } catch (IOException | URISyntaxException e) {
            logger.error("Failed to open browser for {}: {}", url, e.getMessage());
        }
    }

    void onExitClicked() {
        shutdown();
    }

    void shutdown() {
        logger.info("Shutdown initiated from system tray");
        systemTray.shutdown();
        new Thread(() -> {
            logger.info("Closing Spring application context");
            context.close();
        }).start();
    }
}
