package com.amazon.aws.tray_app.source.chunking;

import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties(prefix = "source.prechunk")
public class PrechunkProperties {

    private boolean enabled = true;
    private int copyWorkers = 2;

    public boolean isEnabled() {
        return enabled;
    }

    public void setEnabled(boolean enabled) {
        this.enabled = enabled;
    }

    public int getCopyWorkers() {
        return copyWorkers;
    }

    public void setCopyWorkers(int copyWorkers) {
        if (copyWorkers < 1) {
            throw new IllegalArgumentException(
                    "source.prechunk.copy-workers must be at least 1");
        }
        this.copyWorkers = copyWorkers;
    }
}
