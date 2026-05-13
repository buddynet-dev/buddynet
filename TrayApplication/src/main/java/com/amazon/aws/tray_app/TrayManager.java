package com.amazon.aws.tray_app;

import com.amazon.aws.tray_app.config.TrayProperties;
import com.amazon.aws.tray_app.util.IconResourceLoader;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

import javax.swing.*;
import java.awt.*;

@Component
public class TrayManager {

    private static final Logger logger = LoggerFactory.getLogger(TrayManager.class);

    private final ConfigurableApplicationContext context;
    private final TrayProperties trayProperties;

    private SystemTray systemTray;
    private TrayIcon trayIcon;
    private CheckboxMenuItem toggleMenuItem;
    private volatile boolean nodeEnabled = false;
    private Thread keepAliveThread;

    /**
     * Constructs a TrayManager with required dependencies.
     *
     * @param context the Spring application context
     * @param trayProperties configuration properties for the tray
     */
    public TrayManager(ConfigurableApplicationContext context, TrayProperties trayProperties) {
        this.context = context;
        this.trayProperties = trayProperties;
    }

    /**
     * Listens for ApplicationReadyEvent and initializes the system tray.
     * All AWT operations are ran on the Event Dispatch Thread since AWT methods are not all 'thread-safe'.
     */
    @EventListener(ApplicationReadyEvent.class)
    public void onApplicationReady() {
        SwingUtilities.invokeLater(this::initialize);
    }

    /**
     * Initializes the system tray with icon and menu.
     * Checks if SystemTray is supported before attempting initialization.
     *
     */
    void initialize() {
        // Check if system tray is supported on this platform
        if (!SystemTray.isSupported()) {
            logger.warn("System tray not supported on this platform. Application will continue without tray UI.");
            return;
        }

        try {
            logger.info("Initializing system tray...");

            systemTray = SystemTray.getSystemTray();
            createTrayIcon();

            logger.info("System tray initialization successful");

            startKeepAliveThread();

        } catch (Exception e) {
            logger.error("Failed to initialize system tray: {}", e.getMessage(), e);
        }
    }

    /**
     * Starts a non-daemon thread to prevent JVM exits.
     * Since JVM waits for all non-daemon threads to finish executing before exit, this method blocks exit until
     * the shutdown method is called, in which it is interrupted.
     */
    private void startKeepAliveThread() {
        keepAliveThread = new Thread(() -> {
            try {
                Thread.currentThread().join();
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        });
        keepAliveThread.setDaemon(false);
        keepAliveThread.start();
        logger.debug("Keep-alive thread started.");
    }

    /**
     * Creates and configures the tray icon with popup menu.
     * Loads the icon using IconResourceLoader and adds it to the system tray.
     *
     */
    private void createTrayIcon() {
        try {
            Image iconImage = IconResourceLoader.loadIcon(trayProperties.getIconPath());

            trayIcon = new TrayIcon(iconImage);
            trayIcon.setImageAutoSize(true);
            //bilinearly interpolates if user-platform pixel size does not match the provided icon's dimensions.

            trayIcon.setToolTip("Tray Application");

            PopupMenu popupMenu = createPopupMenu();
            trayIcon.setPopupMenu(popupMenu);

            systemTray.add(trayIcon);

            logger.info("Tray icon created and added to system tray successfully");

        } catch (AWTException e) {
            logger.error("Failed to add tray icon to system tray: {}", e.getMessage(), e);
            logger.warn("Application will continue without tray icon");
        }
    }

    /**
     * Creates the popup menu that the user will see when they click on the application.
     * The menu consists of: two menu items (one for the toggle, one for the button) and an 'Exit' option.
     * TODO: Add functionality to the toggle item and the button.
     *
     * @return configured PopupMenu with all menu items and action listeners
     */
    private PopupMenu createPopupMenu() {
        PopupMenu menu = new PopupMenu();

        toggleMenuItem = new CheckboxMenuItem("Node: OFF", false);
        //TODO: Add action listener that calls a handler method when clicked.
        menu.add(toggleMenuItem);

        MenuItem submitItem = new MenuItem("Submit Job");
        //TODO: Add action listener that calls a handler method when clicked.
        menu.add(submitItem);

        menu.addSeparator();

        MenuItem exitItem = new MenuItem("Exit");
        exitItem.addActionListener(e -> shutdown());
        menu.add(exitItem);

        return menu;
    }

    /**
     * Initiates shutdown of the application.
     * First removes the tray icon from the user's toolbar, then interrupts the keep-alive thread used to keep
     * the application running, and then closes the Spring application with context.close().
     *
     */
    private void shutdown() {
        logger.info("Shutdown initiated from system tray");

        if (systemTray != null && trayIcon != null) {
            systemTray.remove(trayIcon);
            trayIcon = null;
            logger.debug("Tray icon removed from system tray");
        }

        if (keepAliveThread != null && keepAliveThread.isAlive()) {
            keepAliveThread.interrupt();
            logger.debug("Keep-alive thread interrupted");
        }

        new Thread(() -> {
            try {
                logger.info("Closing Spring application context");
                context.close();
            } finally {
                System.exit(0);
            }
        }).start();
    }

}
