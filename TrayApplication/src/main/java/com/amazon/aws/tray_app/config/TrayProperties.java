package com.amazon.aws.tray_app.config;

import jakarta.validation.constraints.NotBlank;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

@ConfigurationProperties(prefix = "tray")
@Validated
public class TrayProperties {

    @NotBlank(message = "Icon path must not be blank")
    private String iconPath = "/icons/icon_green.png";

    public String getIconPath() {
        return iconPath;
    }

    public void setIconPath(String iconPath) {
        this.iconPath = iconPath;
    }
}
