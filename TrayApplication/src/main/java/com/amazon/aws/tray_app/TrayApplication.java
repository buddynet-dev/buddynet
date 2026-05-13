package com.amazon.aws.tray_app;

import com.amazon.aws.tray_app.config.TrayProperties;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.EnableConfigurationProperties;

@SpringBootApplication
@EnableConfigurationProperties(TrayProperties.class)
public class TrayApplication {

    public static void main(String[] args) {
        SpringApplication.run(TrayApplication.class, args);
    }

}
