package com.amazon.aws.tray_app.config;

import jakarta.validation.constraints.NotBlank;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.context.annotation.Configuration;
import org.springframework.validation.annotation.Validated;

/**
 * Configuration properties for the system tray UI.
 */
@ConfigurationProperties(prefix = "tray")
@Validated
public class TrayProperties {

    /**
     * Resource path to the tray icon image. Not blank constraint is added. A tray icon must always be present.
     * Default: /icons/tray-icon.png
     */
    @NotBlank(message = "Icon path must not be blank")
    private String iconPath = "/icons/icon_green.png";

    /**
     * React frontend application URL. A not blank constraint is added. The default URL must always be provided.
     * Default: http://localhost:5173. Might be changed in the future -- the binding to the frontend is not fully
     * implemented yet.
     */
    @NotBlank(message = "Frontend URL must not be blank")
    private String frontendUrl = "http://localhost:5173";

    public String getIconPath() {
        return iconPath;
    }

    public void setIconPath(String iconPath) {
        this.iconPath = iconPath;
    }

    public String getFrontendUrl() {
        return frontendUrl;
    }

    public void setFrontendUrl(String frontendUrl) {
        this.frontendUrl = frontendUrl;
    }
}
