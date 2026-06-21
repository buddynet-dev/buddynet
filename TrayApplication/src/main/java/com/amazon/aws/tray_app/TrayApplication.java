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
