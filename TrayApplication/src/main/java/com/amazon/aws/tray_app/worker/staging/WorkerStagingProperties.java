package com.amazon.aws.tray_app.worker.staging;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.util.unit.DataSize;

/**
 * Worker-side storage and network settings for pre-staged chunks.
 */
@ConfigurationProperties("worker.staging")
public class WorkerStagingProperties {

    private DataSize maxCacheSize = DataSize.ofGigabytes(4);
    private String cacheDirectory = "";
    private int connectTimeoutMs = 2000;
    private int readTimeoutMs = 300000;

    public DataSize getMaxCacheSize() {
        return maxCacheSize;
    }

    public void setMaxCacheSize(DataSize maxCacheSize) {
        if (maxCacheSize == null || maxCacheSize.toBytes() <= 0) {
            throw new IllegalArgumentException(
                    "worker.staging.max-cache-size must be positive");
        }
        this.maxCacheSize = maxCacheSize;
    }

    public String getCacheDirectory() {
        return cacheDirectory;
    }

    public void setCacheDirectory(String cacheDirectory) {
        this.cacheDirectory = cacheDirectory == null ? "" : cacheDirectory.trim();
    }

    public int getConnectTimeoutMs() {
        return connectTimeoutMs;
    }

    public void setConnectTimeoutMs(int connectTimeoutMs) {
        if (connectTimeoutMs <= 0) {
            throw new IllegalArgumentException(
                    "worker.staging.connect-timeout-ms must be positive");
        }
        this.connectTimeoutMs = connectTimeoutMs;
    }

    public int getReadTimeoutMs() {
        return readTimeoutMs;
    }

    public void setReadTimeoutMs(int readTimeoutMs) {
        if (readTimeoutMs <= 0) {
            throw new IllegalArgumentException(
                    "worker.staging.read-timeout-ms must be positive");
        }
        this.readTimeoutMs = readTimeoutMs;
    }
}
