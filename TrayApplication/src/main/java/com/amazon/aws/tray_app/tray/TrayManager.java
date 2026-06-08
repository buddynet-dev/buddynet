package com.amazon.aws.tray_app.tray;

import com.amazon.aws.tray_app.config.PortSelector;
import com.amazon.aws.tray_app.config.TrayProperties;
import com.amazon.aws.tray_app.utils.IconResourceLoader;
import com.amazon.aws.tray_app.worker.WorkerService;
import dorkbox.systemTray.*;
import dorkbox.systemTray.Checkbox;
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

import javax.swing.*;
import java.awt.*;
import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.net.URISyntaxException;

@Component
public class TrayManager {

    private static final Logger logger = LoggerFactory.getLogger(TrayManager.class);

    private final ConfigurableApplicationContext context;
    private final TrayProperties trayProperties;
    private final SystemTray systemTray;
    private final PortSelector portSelector;
    private final WorkerService workerService;

    volatile boolean initialized = false;
    volatile boolean browserOpened = false;
    volatile Boolean displayedWorkerEnabled = null;

    Checkbox toggleCheckbox = new Checkbox();

    /**
     * Constructs a TrayManager with required dependencies.
     *
     * @param context the Spring application context
     * @param trayProperties configuration properties for the tray
     * @param systemTray the system tray instance on the platform (if it exists)
     */
    public TrayManager(ConfigurableApplicationContext context, TrayProperties trayProperties,
                       SystemTray systemTray, PortSelector portSelector, WorkerService workerService) {
        if(systemTray == null) {
            throw new IllegalStateException("""
                    The application is not supported on this platform.
                    The application requires a system tray and it cannot run without one.
                    """);
        }
        this.context = context;
        this.trayProperties = trayProperties;
        this.systemTray = systemTray;
        this.portSelector = portSelector;
        this.workerService = workerService;
    }

    /**
     * Listens for ApplicationReadyEvent and initializes the system tray.
     * Dorkbox handles threading itself. Therefore, there is no need to use SwingUtilities.invokeLater() to explicitly
     * run the code on the Event Dispatch Thread.
     *
     * NOTE: If an AWT component is modified inside a handler, you must then wrap that functionality around
     * SwingUtilities.invokeLater(() -> {…}) in order to prevent bugs. This class currently has no AWT components.
     */
    @EventListener(ApplicationReadyEvent.class)
    public void onApplicationReady() {
        initialize();
    }

    /**
     * Initializes the system tray with icon and menu.
     * Checks if SystemTray is supported before attempting initialization.
     *
     */
    void initialize() {
        //initialize() should ignore any method call if the tray icon was already created. ∴ idempotent.
        if(initialized) {
            return;
        }

        try {
            logger.info("Creating tray icon…");
            createTrayIcon();
            logger.info("System tray initialization successful");


        } catch (Exception e) {
            logger.error("Failed to initialize system tray: {}", e.getMessage(), e);
        }
    }



    /**
     * Creates and configures the tray icon with popup menu.
     * Loads the icon using IconResourceLoader and adds it to the system tray.
     *
     */
    void createTrayIcon() {
        try {
            InputStream iconStream = IconResourceLoader.loadIcon(trayProperties.getIconPath());

            systemTray.setImage(iconStream);
            systemTray.setTooltip("Tray Application");

            buildMenu(systemTray.getMenu());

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

    void buildMenu(Menu menu) {
        toggleCheckbox = new Checkbox(workerToggleLabel(workerService.status().enabled()), e -> {
            onCheckboxClicked();
        });
        displayedWorkerEnabled = workerService.status().enabled();
        menu.add(toggleCheckbox);

        menu.add(new MenuItem("Submit Job", e -> {
            onSubmitJobClicked();
        }));

        menu.add(new Separator());

        menu.add(new MenuItem("Exit", e -> onExitClicked()));

    }

    void onCheckboxClicked() {
        boolean enabled = !workerService.status().enabled();
        workerService.setWorkerEnabled(enabled);
        updateWorkerToggle(enabled);

    }

    @Scheduled(fixedDelay = 1000)
    void syncWorkerToggleText() {
        if (!initialized || toggleCheckbox == null) {
            return;
        }

        boolean enabled = workerService.status().enabled();
        if (displayedWorkerEnabled == null || displayedWorkerEnabled != enabled) {
            updateWorkerToggle(enabled);
        }
    }

    private void updateWorkerToggle(boolean enabled) {
        toggleCheckbox.setText(workerToggleLabel(enabled));
        displayedWorkerEnabled = enabled;
    }

    private String workerToggleLabel(boolean enabled) {
        return enabled ? "Worker: ON" : "Worker: OFF";
    }

    void onSubmitJobClicked() {
        if(!browserOpened) {
            openBrowser("http://localhost:" + portSelector.getAvailablePort());
            browserOpened = true;
        }
    }

     void openBrowser(String url) {
        try {
            if(Desktop.isDesktopSupported()) {
                Desktop.getDesktop().browse(new URI(url));
            }
        } catch (IOException e) {
            logger.error("Default browser cannot be found");
        } catch (URISyntaxException ex) {
            logger.error("Malformed URL.");
        }

    }

    void onExitClicked() {
        shutdown();
    }

    /**
     * Initiates shutdown of the application.
     * After the system tray shutdown, closes the application context manually for graceful shutdown.
     */
    void shutdown() {
        logger.info("Shutdown initiated from system tray");

        systemTray.shutdown();


        new Thread(() -> {
            logger.info("Closing Spring application context");
            context.close();
        }).start();
    }

}
