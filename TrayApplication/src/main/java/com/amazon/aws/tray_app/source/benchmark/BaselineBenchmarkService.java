package com.amazon.aws.tray_app.source.benchmark;

import com.amazon.aws.tray_app.config.BenchmarkProperties;
import com.amazon.aws.tray_app.source.schema.ColumnDefinition;
import com.amazon.aws.tray_app.source.schema.CsvSchema;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.ResultSetMetaData;
import java.sql.SQLException;
import java.sql.Statement;

/**
 * Runs the per-chunk SQL against the full source file using a single DuckDB
 * connection — no chunking, no HTTP, no temp files. This is the native DuckDB
 * baseline we compare distributed execution against.
 */
@Service
public class BaselineBenchmarkService {

    private static final Logger log = LoggerFactory.getLogger(BaselineBenchmarkService.class);

    private final BenchmarkProperties benchmarkProperties;

    public BaselineBenchmarkService(BenchmarkProperties benchmarkProperties) {
        this.benchmarkProperties = benchmarkProperties;
    }

    public long runBaselineMs(Path filePath, CsvSchema schema, String perChunkSql) {
        if (!benchmarkProperties.isBaseline()) {
            return -1;
        }

        log.info("[benchmark] running baseline — full-file DuckDB on {}", filePath.getFileName());
        long t0 = System.nanoTime();
        try (Connection conn = DriverManager.getConnection("jdbc:duckdb:");
             Statement stmt = conn.createStatement()) {
            String path = escapePath(filePath);
            stmt.execute("CREATE TEMP VIEW input_table AS SELECT * FROM read_csv('"
                    + path + "', HEADER=true, AUTO_DETECT=false, columns=" + columnsMap(schema) + ")");
            try (ResultSet rs = stmt.executeQuery(perChunkSql)) {
                consumeFully(rs);
            }
        } catch (SQLException e) {
            log.warn("[benchmark] baseline query failed: {}", e.getMessage());
            return -1;
        }
        return (System.nanoTime() - t0) / 1_000_000;
    }

    private void consumeFully(ResultSet rs) throws SQLException {
        ResultSetMetaData metadata = rs.getMetaData();
        int columnCount = metadata.getColumnCount();
        long rows = 0;
        while (rs.next()) {
            for (int i = 1; i <= columnCount; i++) {
                rs.getObject(i);
            }
            rows++;
        }
        log.info("[benchmark] baseline consumed {} row(s)", rows);
    }

    private String columnsMap(CsvSchema schema) {
        StringBuilder sb = new StringBuilder("{");
        for (int i = 0; i < schema.columns().size(); i++) {
            ColumnDefinition col = schema.columns().get(i);
            if (i > 0) sb.append(", ");
            sb.append("'").append(escape(col.name())).append("': '")
              .append(escape(col.type())).append("'");
        }
        return sb.append("}").toString();
    }

    private String escapePath(Path path) {
        return path.toAbsolutePath().toString()
                .replace("\\", "/")
                .replace("'", "''");
    }

    private String escape(String value) {
        return value.replace("'", "''");
    }
}
