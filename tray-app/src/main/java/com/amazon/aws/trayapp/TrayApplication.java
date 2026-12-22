package com.amazon.aws.trayapp;

import com.amazon.aws.trayapp.config.BenchmarkProperties;
import com.amazon.aws.trayapp.config.NodeProperties;
import com.amazon.aws.trayapp.config.QueryResultProperties;
import com.amazon.aws.trayapp.config.RegistryProperties;
import com.amazon.aws.trayapp.config.SourceProperties;
import com.amazon.aws.trayapp.config.TrayProperties;
import com.amazon.aws.trayapp.config.WorkerProperties;
import com.amazon.aws.trayapp.source.chunking.preparation.PrechunkProperties;
import com.amazon.aws.trayapp.worker.staging.WorkerStagingProperties;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.scheduling.annotation.EnableScheduling;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

@SpringBootApplication
@EnableScheduling
@EnableConfigurationProperties({
        TrayProperties.class,
        RegistryProperties.class,
        BenchmarkProperties.class,
        NodeProperties.class,
        SourceProperties.class,
        QueryResultProperties.class,
        WorkerProperties.class,
        PrechunkProperties.class,
        WorkerStagingProperties.class
})
public class TrayApplication {

    private static final Path CONFIG_FILE = Path.of(
            System.getProperty("user.home"), ".config", "tray-app", "application.properties");

    public static void main(String[] args) {
        // Must run before any AWT class is touched (headless-ness is
        // determined once, lazily, on first access). `mvn spring-boot:run`
        // forces this via pom.xml's jvmArguments; `java -jar` has no
        // equivalent mechanism, so it has to happen here instead. Without
        // it, Java's own headless auto-detection is unreliable on at least
        // some Wayland sessions - confirmed: a real display was reachable
        // (DISPLAY/WAYLAND_DISPLAY both set, an X11/Wayland session was
        // genuinely running) but GraphicsEnvironment.isHeadless() still
        // auto-detected true, breaking both the tray icon and the Swing
        // local-file picker. Forcing it false here is exactly what
        // SystemTraySupportCondition already protects against if it's ever
        // wrong: any genuine display failure still degrades gracefully
        // instead of crashing.
        System.setProperty("java.awt.headless", "false");

        ensureConfigFileExists();
        System.setProperty("spring.config.additional-location",
                "optional:file:" + CONFIG_FILE.toAbsolutePath());
        SpringApplication.run(TrayApplication.class, args);
    }

    private static void ensureConfigFileExists() {
        if (Files.exists(CONFIG_FILE)) return;
        try {
            Files.createDirectories(CONFIG_FILE.getParent());
            Files.write(CONFIG_FILE, List.of(
                    "# BuddyNet configuration",
                    "# Edit this file and restart the app for changes to take effect.",
                    "",
                    "# Registry URL (required) — the address of the BuddyNet registry service.",
                    "# registry.url=http://registry-host:1881",
                    "",
                    "# Network interface to advertise to other nodes (optional — auto-detected if blank).",
                    "# node.interface=eth0",
                    "",
                    "# Human-readable name for this node (optional — auto-generated if blank).",
                    "# node.display-name=My Laptop",
                    "",
                    "# Port this node listens on. If it's in use the next free port is tried.",
                    "# node.port=8080",
                    "",
                    "# Jobs are shared with other nodes. Set to false to run them on this machine only.",
                    "# source.distribute=false",
                    "",
                    "# CSV chunk size sent to each worker.",
                    "# source.chunk-size=32MB",
                    "",
                    "# Directory for spooling incoming Arrow result files.",
                    "# Leave blank to use the system temp directory.",
                    "# source.results.spool-directory=",
                    "",
                    "# Maximum disk space the worker-side staging cache may use.",
                    "# worker.staging.max-cache-size=4GB",
                    "",
                    "# Directory for the worker staging cache.",
                    "# Leave blank to use the system temp directory.",
                    "# worker.staging.cache-directory="
            ));
            System.out.println("Created default config: " + CONFIG_FILE.toAbsolutePath());
        } catch (IOException e) {
            System.err.println("Warning: could not create config file: " + e.getMessage());
        }
    }

}
