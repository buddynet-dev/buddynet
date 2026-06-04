package com.amazon.aws.tray_app;

import com.amazon.aws.tray_app.config.BenchmarkProperties;
import com.amazon.aws.tray_app.config.RegistryProperties;
import com.amazon.aws.tray_app.config.TrayProperties;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.scheduling.annotation.EnableScheduling;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.Scanner;

@SpringBootApplication
@EnableScheduling
@EnableConfigurationProperties({TrayProperties.class, RegistryProperties.class, BenchmarkProperties.class})
public class TrayApplication {

    private static final Path CONFIG_FILE = Path.of(
            System.getProperty("user.home"), ".config", "tray-app", "application.properties");

    public static void main(String[] args) {
        ensureRegistryUrl();
        System.setProperty("spring.config.additional-location",
                "optional:file:" + CONFIG_FILE.toAbsolutePath());
        SpringApplication.run(TrayApplication.class, args);
    }

    private static void ensureRegistryUrl() {
        if (registryUrlConfigured()) return;

        System.out.print("Registry URL: ");
        String url = new Scanner(System.in).nextLine().strip();

        try {
            Files.createDirectories(CONFIG_FILE.getParent());
            Files.writeString(CONFIG_FILE, "registry.url=" + url + "\n",
                    StandardOpenOption.CREATE, StandardOpenOption.APPEND);
        } catch (IOException e) {
            throw new UncheckedIOException("Failed to save registry URL", e);
        }
    }

    private static boolean registryUrlConfigured() {
        if (!Files.exists(CONFIG_FILE)) return false;
        try {
            return Files.readString(CONFIG_FILE).contains("registry.url=");
        } catch (IOException e) {
            return false;
        }
    }
}
