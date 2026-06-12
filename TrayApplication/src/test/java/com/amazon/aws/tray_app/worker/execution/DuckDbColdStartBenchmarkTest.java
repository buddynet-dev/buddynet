package com.amazon.aws.tray_app.worker.execution;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.Statement;
import java.util.LongSummaryStatistics;

/**
 * Measures the cost of opening a fresh in-process DuckDB connection ("cold start")
 * versus reusing a single connection across queries.
 *
 * <p>This isolates the per-task connection overhead that the distributed executor pays
 * when it opens a new {@code jdbc:duckdb:} connection per chunk. It is the empirical
 * basis for deciding whether connection reuse is worth pursuing as an optimization.
 *
 * <p>Disabled by default — it is a measurement tool, not a correctness check. Run with:
 * <pre>
 *   mvn -f TrayApplication/pom.xml test -Dtest=DuckDbColdStartBenchmarkTest -DrunDuckDbBenchmark=true
 * </pre>
 */
public class DuckDbColdStartBenchmarkTest {

    private static final int WARMUP = 5;
    private static final int ITERATIONS = 50;
    private static final String QUERY = "SELECT 42 AS answer";

    @Test
    @EnabledIfSystemProperty(named = "runDuckDbBenchmark", matches = "true")
    void measureColdStartVsReuse() throws Exception {
        // Warm up the JVM + DuckDB native library so we measure steady-state cost.
        for (int i = 0; i < WARMUP; i++) {
            runWithFreshConnection();
        }
        try (Connection warm = DriverManager.getConnection("jdbc:duckdb:")) {
            for (int i = 0; i < WARMUP; i++) {
                runOn(warm);
            }
        }

        LongSummaryStatistics fresh = new LongSummaryStatistics();
        for (int i = 0; i < ITERATIONS; i++) {
            long t0 = System.nanoTime();
            runWithFreshConnection();
            fresh.accept((System.nanoTime() - t0) / 1_000_000);
        }

        LongSummaryStatistics reused = new LongSummaryStatistics();
        try (Connection conn = DriverManager.getConnection("jdbc:duckdb:")) {
            for (int i = 0; i < ITERATIONS; i++) {
                long t0 = System.nanoTime();
                runOn(conn);
                reused.accept((System.nanoTime() - t0) / 1_000_000);
            }
        }

        long savedTotal = fresh.getSum() - reused.getSum();
        long savedPerTask = (fresh.getSum() - reused.getSum()) / ITERATIONS;

        System.out.println("=== DuckDB cold-start benchmark ===");
        System.out.printf("iterations: %d (after %d warmup)%n", ITERATIONS, WARMUP);
        System.out.printf("new connection per query : total=%dms avg=%.2fms min=%dms max=%dms%n",
                fresh.getSum(), fresh.getAverage(), fresh.getMin(), fresh.getMax());
        System.out.printf("reuse single connection  : total=%dms avg=%.2fms min=%dms max=%dms%n",
                reused.getSum(), reused.getAverage(), reused.getMin(), reused.getMax());
        System.out.printf("saved by reuse           : total=%dms (avg %dms/query)%n",
                savedTotal, savedPerTask);
    }

    private void runWithFreshConnection() throws Exception {
        try (Connection conn = DriverManager.getConnection("jdbc:duckdb:")) {
            runOn(conn);
        }
    }

    private void runOn(Connection conn) throws Exception {
        try (Statement st = conn.createStatement();
             ResultSet rs = st.executeQuery(QUERY)) {
            while (rs.next()) {
                rs.getObject(1);
            }
        }
    }
}
