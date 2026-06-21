package com.amazon.aws.tray_app.source.chunking.preparation;

import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties(prefix = "source.prechunk")
public class PrechunkProperties {

    private boolean enabled = true;
    private int copyWorkers = 2;
    private double localShare = 0.75;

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

    public double getLocalShare() {
        return localShare;
    }

    public void setLocalShare(double localShare) {
        if (Double.isNaN(localShare)
                || localShare < 0.0
                || localShare > 1.0) {
            throw new IllegalArgumentException(
                    "source.prechunk.local-share must be between 0.0 and 1.0");
        }
        this.localShare = localShare;
    }
}
