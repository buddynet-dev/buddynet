package com.amazon.aws.tray_app.admin;

import com.amazon.aws.tray_app.config.BenchmarkProperties;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

@RestController
@RequestMapping("/admin/benchmark")
public class BenchmarkToggleController {

    private final BenchmarkProperties benchmarkProperties;

    public BenchmarkToggleController(BenchmarkProperties benchmarkProperties) {
        this.benchmarkProperties = benchmarkProperties;
    }

    @GetMapping("/status")
    public Map<String, Boolean> status() {
        return Map.of(
                "enabled", benchmarkProperties.isEnabled(),
                "baseline", benchmarkProperties.isBaseline()
        );
    }

    @PostMapping("/toggle")
    public Map<String, Boolean> toggle() {
        boolean newValue = benchmarkProperties.toggleEnabled();
        return Map.of(
                "enabled", newValue,
                "baseline", benchmarkProperties.isBaseline()
        );
    }

    @PostMapping("/baseline/toggle")
    public Map<String, Boolean> toggleBaseline() {
        boolean newValue = benchmarkProperties.toggleBaseline();
        return Map.of(
                "enabled", benchmarkProperties.isEnabled(),
                "baseline", newValue
        );
    }
}
