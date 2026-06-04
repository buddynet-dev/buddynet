package com.amazon.aws.tray_app.config;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Runtime-toggleable benchmark settings. Defaults are off so normal operation
 * produces no extra output. Toggle at runtime via POST /admin/benchmark/toggle.
 */
@ConfigurationProperties(prefix = "benchmark")
@Validated
public class BenchmarkProperties {

    private final AtomicBoolean enabled = new AtomicBoolean(false);
    private final AtomicBoolean baseline = new AtomicBoolean(false);

    public boolean isEnabled() {
        return enabled.get();
    }

    public void setEnabled(boolean value) {
        enabled.set(value);
    }

    public boolean isBaseline() {
        return baseline.get();
    }

    public void setBaseline(boolean value) {
        baseline.set(value);
    }

    public boolean toggleEnabled() {
        boolean expected;
        do {
            expected = enabled.get();
        } while (!enabled.compareAndSet(expected, !expected));
        return !expected;
    }

    public boolean toggleBaseline() {
        boolean expected;
        do {
            expected = baseline.get();
        } while (!baseline.compareAndSet(expected, !expected));
        return !expected;
    }
}
