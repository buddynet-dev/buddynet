package com.amazon.aws.tray_app;

import com.amazon.aws.tray_app.config.BenchmarkProperties;
import com.amazon.aws.tray_app.config.RegistryProperties;
import com.amazon.aws.tray_app.config.TrayProperties;
import com.amazon.aws.tray_app.source.chunking.preparation.PrechunkProperties;
import com.amazon.aws.tray_app.worker.staging.WorkerStagingProperties;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.scheduling.annotation.EnableScheduling;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

@SpringBootApplication
@EnableScheduling
@EnableConfigurationProperties({
        TrayProperties.class,
        RegistryProperties.class,
        BenchmarkProperties.class,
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

        if (!registryUrlConfigured()) {
            System.err.println("registry.url is not set.");
            System.err.println("Add it to: " + CONFIG_FILE.toAbsolutePath());
            System.err.println("  registry.url=https://your-registry.example.com");
            System.exit(1);
        }
        System.setProperty("spring.config.additional-location",
                "optional:file:" + CONFIG_FILE.toAbsolutePath());
        SpringApplication.run(TrayApplication.class, args);
    }

    private static boolean registryUrlConfigured() {
        if (!Files.exists(CONFIG_FILE)) return false;
        try {
            return Files.lines(CONFIG_FILE)
                    .map(String::strip)
                    .filter(line -> !line.startsWith("#"))
                    .anyMatch(line -> line.startsWith("registry.url="));
        } catch (IOException e) {
            return false;
        }
    }
}
