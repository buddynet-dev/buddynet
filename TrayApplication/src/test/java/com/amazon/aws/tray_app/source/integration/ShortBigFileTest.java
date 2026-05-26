package com.amazon.aws.tray_app.source.integration;

import com.amazon.aws.tray_app.source.chunking.ChunkBoundary;
import com.amazon.aws.tray_app.source.chunking.ChunkBoundarySeeker;
import com.amazon.aws.tray_app.source.chunking.ChunkingResult;
import com.amazon.aws.tray_app.source.query.QueryPlanner;
import com.amazon.aws.tray_app.source.query.QueryValidator;
import com.amazon.aws.tray_app.source.query.AggregationRewriter;
import com.amazon.aws.tray_app.source.query.dto.CsvSchema;
import com.amazon.aws.tray_app.source.query.dto.ColumnDefinition;
import com.amazon.aws.tray_app.source.query.dto.PlanningRequest;
import com.amazon.aws.tray_app.source.query.dto.PlanningResult;

import java.io.*;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.*;
import java.util.ArrayList;
import java.util.List;

/**
 * Fast integration test using only the first 512 MB of big_test.csv.
 * Extracts first 512 MB, divides into 32 MB chunks, and tests distributed query execution.
 * 
 * Run with: mvn exec:java -Dexec.mainClass="com.amazon.aws.tray_app.source.integration.ShortBigFileTest"
 */
public class ShortBigFileTest {
    
    private final ChunkBoundarySeeker chunker = new ChunkBoundarySeeker();
    private final QueryPlanner planner = new QueryPlanner(new QueryValidator(), new AggregationRewriter());
    
    public static void main(String[] args) {
        ShortBigFileTest test = new ShortBigFileTest();
        
        try {
            // Configuration
            Path csvPath = Path.of("big_test.csv");
            long testSizeBytes = 512 * 1024 * 1024;  // Use first 512 MB only
            long chunkSizeBytes = 16 * 1024 * 1024;  // Divide into 1 MB chunks
            
            System.out.println("=".repeat(80));
            System.out.println("SHORT BIG FILE TEST - First 512 MB Only (No Extraction)");
            System.out.println("=".repeat(80));
            System.out.println("File: " + csvPath);
            System.out.println("Test size: " + (testSizeBytes / (1024 * 1024)) + " MB");
            System.out.println("Chunk size: " + (chunkSizeBytes / (1024 * 1024)) + " MB");
            System.out.println();
            
            // Step 1: Detect schema
            System.out.println("[Step 1] Detecting CSV schema...");
            CsvSchema schema = test.detectSchema(csvPath);
            System.out.println("    Detected schema:");
            for (ColumnDefinition col : schema.columns()) {
                System.out.println("      - " + col.name() + ": " + col.type());
            }
            System.out.println();
            
            // Step 2: Chunk the first 512 MB
            System.out.println("[Step 2] Chunking first 512 MB...");
            long chunkStartTime = System.nanoTime();
            
            ChunkingResult chunkingResult = test.chunkFirstNBytes(csvPath, testSizeBytes, chunkSizeBytes);
            
            long chunkEndTime = System.nanoTime();
            long chunkDurationMs = (chunkEndTime - chunkStartTime) / 1_000_000;
            
            System.out.println("    Chunking: " + chunkDurationMs + " ms");
            System.out.println("    Chunks: " + chunkingResult.chunks().size());
            System.out.println();
            
            // Step 3: Define test queries
            List<String> testQueries = List.of(
                "SELECT COUNT(*) AS total_rows FROM data",
                "SELECT SUM(traffic_count) AS total_traffic FROM data",
                "SELECT AVG(latitude) AS avg_lat FROM data",
                "SELECT MIN(traffic_count) AS min_traffic, MAX(traffic_count) AS max_traffic FROM data",
                "SELECT state, COUNT(*) AS count FROM data GROUP BY state",
                "SELECT state, SUM(traffic_count) AS total FROM data GROUP BY state ORDER BY state"
            );
            
            // Step 4: Run tests for each query
            for (int i = 0; i < testQueries.size(); i++) {
                String query = testQueries.get(i);
                System.out.println("-".repeat(80));
                System.out.println("Query " + (i + 1) + "/" + testQueries.size() + ": " + query);
                System.out.println("-".repeat(80));
                
                test.runQueryTest(csvPath, chunkingResult, schema, query);
                System.out.println();
            }
            
            System.out.println("=".repeat(80));
            System.out.println("TEST COMPLETED SUCCESSFULLY");
            System.out.println("=".repeat(80));
            
        } catch (Exception e) {
            System.err.println("Test failed: " + e.getMessage());
            e.printStackTrace();
            System.exit(1);
        }
    }
    
    /**
     * Chunk only the first N bytes of a CSV file.
     */
    private ChunkingResult chunkFirstNBytes(Path csvPath, long maxBytes, long chunkSize) throws IOException {
        try (RandomAccessFile raf = new RandomAccessFile(csvPath.toFile(), "r")) {
            // Read header to find header boundary
            String header = raf.readLine();
            long headerEnd = header.length() + 1; // +1 for newline
            ChunkBoundary headerBoundary = new ChunkBoundary(0, headerEnd);
            
            // Calculate chunks within the first maxBytes
            List<ChunkBoundary> chunks = new ArrayList<>();
            long currentPos = headerEnd;
            long fileLimit = Math.min(maxBytes, raf.length());
            
            while (currentPos < fileLimit) {
                long chunkStart = currentPos;
                long targetEnd = Math.min(chunkStart + chunkSize, fileLimit);
                
                // If not at end of file, find next newline
                long chunkEnd;
                if (targetEnd < fileLimit) {
                    // Seek to target end position
                    raf.seek(targetEnd);
                    raf.readLine(); // Read to end of current line
                    chunkEnd = Math.min(raf.getFilePointer(), fileLimit);
                } else {
                    chunkEnd = fileLimit;
                }
                
                // Safety check: ensure we're making progress
                if (chunkEnd <= chunkStart) {
                    chunkEnd = chunkStart + 1; // Force at least 1 byte progress
                }
                
                chunks.add(new ChunkBoundary(chunkStart, chunkEnd));
                currentPos = chunkEnd;
            }
            
            return new ChunkingResult(headerBoundary, chunks);
        }
    }
    
    /**
     * Run a single query test: single-machine vs distributed execution.
     */
    private void runQueryTest(Path csvPath, ChunkingResult chunkingResult, CsvSchema schema, String query) throws Exception {
        // Step 1: Plan the query
        System.out.println("\n[1] Planning query...");
        long planStartTime = System.nanoTime();
        
        PlanningRequest request = new PlanningRequest(query, schema);
        PlanningResult planResult = planner.plan(request);
        
        long planEndTime = System.nanoTime();
        long planDurationMs = (planEndTime - planStartTime) / 1_000_000;
        
        System.out.println("    Planning: " + planDurationMs + " ms");
        System.out.println("    Per-chunk: " + planResult.perChunkSql());
        System.out.println("    Combine: " + planResult.combineSql());
        
        // Step 2: Execute single-machine (baseline)
        System.out.println("\n[2] Single-machine execution...");
        long singleStartTime = System.nanoTime();
        
        List<Row> singleResult = executeSingleMachineOnChunks(csvPath, chunkingResult, query, schema);
        
        long singleEndTime = System.nanoTime();
        long singleDurationMs = (singleEndTime - singleStartTime) / 1_000_000;
        
        System.out.println("    Time: " + singleDurationMs + " ms");
        System.out.println("    Rows: " + singleResult.size());
        printResults("Result", singleResult, 3);
        
        // Step 3: Execute distributed
        System.out.println("\n[3] Distributed execution...");
        long distStartTime = System.nanoTime();
        
        List<Row> distributedResult = executeDistributed(csvPath, chunkingResult, planResult, schema);
        
        long distEndTime = System.nanoTime();
        long distDurationMs = (distEndTime - distStartTime) / 1_000_000;
        
        System.out.println("    Time: " + distDurationMs + " ms");
        System.out.println("    Rows: " + distributedResult.size());
        printResults("Result", distributedResult, 3);
        
        // Step 4: Compare results
        System.out.println("\n[4] Verification...");
        boolean resultsMatch = compareResults(singleResult, distributedResult);
        
        if (resultsMatch) {
            System.out.println("    ✓ Results match!");
        } else {
            System.out.println("    ✗ Results DO NOT match!");
            System.out.println("\n    Expected:");
            printResults("", singleResult, 10);
            System.out.println("\n    Actual:");
            printResults("", distributedResult, 10);
            throw new AssertionError("Distributed execution produced different results");
        }
        
        // Step 5: Performance summary
        double speedup = (double) singleDurationMs / distDurationMs;
        
        System.out.println("\n[5] Performance:");
        System.out.println("    Single-machine:   " + String.format("%6d", singleDurationMs) + " ms");
        System.out.println("    Distributed exec: " + String.format("%6d", distDurationMs) + " ms");
        System.out.println("    Speedup:          " + String.format("%6.2fx", speedup) + 
                         (speedup > 1.0 ? " (faster)" : " (slower - overhead dominates)"));
    }
    
    /**
     * Detect CSV schema by reading the header line.
     */
    private CsvSchema detectSchema(Path csvPath) throws IOException {
        try (BufferedReader reader = new BufferedReader(new FileReader(csvPath.toFile()))) {
            String headerLine = reader.readLine();
            if (headerLine == null) {
                throw new IOException("CSV file is empty");
            }
            
            String[] columnNames = headerLine.split(",");
            List<ColumnDefinition> columns = new ArrayList<>();
            
            // Read first data row to infer types
            String firstDataRow = reader.readLine();
            if (firstDataRow != null) {
                String[] values = firstDataRow.split(",");
                
                for (int i = 0; i < columnNames.length && i < values.length; i++) {
                    String columnName = columnNames[i].trim();
                    String value = values[i].trim();
                    String type = inferType(value);
                    columns.add(new ColumnDefinition(columnName, type));
                }
            } else {
                for (String columnName : columnNames) {
                    columns.add(new ColumnDefinition(columnName.trim(), "VARCHAR"));
                }
            }
            
            return new CsvSchema(columns);
        }
    }
    
    /**
     * Infer DuckDB type from a sample value.
     */
    private String inferType(String value) {
        try {
            Integer.parseInt(value);
            return "INTEGER";
        } catch (NumberFormatException e1) {
            try {
                Double.parseDouble(value);
                return "DOUBLE";
            } catch (NumberFormatException e2) {
                return "VARCHAR";
            }
        }
    }
    
    /**
     * Execute query on the chunked portion only (single machine baseline).
     * Simulates distributed execution by processing chunks one-by-one.
     */
    private List<Row> executeSingleMachineOnChunks(Path csvPath, ChunkingResult chunkingResult, 
                                                    String query, CsvSchema schema) throws Exception {
        int totalChunks = chunkingResult.chunks().size();
        System.out.println("    Processing " + totalChunks + " chunks sequentially:");
        System.out.flush();
        
        System.out.println("    Creating DuckDB connection...");
        System.out.flush();
        try (Connection conn = DriverManager.getConnection("jdbc:duckdb:")) {
            System.out.println("    Connection created, creating table schema...");
            System.out.flush();
            createTableFromSchema(conn, "data", schema);
            System.out.println("    Table created, loading chunks...");
            System.out.flush();
            
            // Load chunks one by one with progress logging
            for (int i = 0; i < totalChunks; i++) {
                ChunkBoundary chunk = chunkingResult.chunks().get(i);
                System.out.println("      Starting chunk " + (i + 1) + "/" + totalChunks + "...");
                System.out.flush();
                long chunkStartTime = System.nanoTime();
                
                loadChunkIntoTable(conn, "data", csvPath, chunk, chunkingResult.headerBoundary());
                
                long chunkEndTime = System.nanoTime();
                long chunkDurationMs = (chunkEndTime - chunkStartTime) / 1_000_000;
                
                System.out.println("      Chunk " + (i + 1) + "/" + totalChunks + ": " + 
                                 chunkDurationMs + " ms");
                System.out.flush();
            }
            
            // Execute query
            System.out.println("    Executing query on combined data...");
            System.out.flush();
            try (Statement stmt = conn.createStatement();
                 ResultSet rs = stmt.executeQuery(query)) {
                return extractRows(rs);
            }
        }
    }
    
    /**
     * Execute query on complete CSV file (single machine).
     */
    private List<Row> executeSingleMachine(Path csvPath, String query, CsvSchema schema) throws SQLException {
        try (Connection conn = DriverManager.getConnection("jdbc:duckdb:")) {
            createTableFromSchema(conn, "data", schema);
            loadCsvIntoTable(conn, "data", csvPath);
            
            try (Statement stmt = conn.createStatement();
                 ResultSet rs = stmt.executeQuery(query)) {
                return extractRows(rs);
            }
        }
    }
    
    /**
     * Execute query in distributed mode: per-chunk + combine.
     */
    private List<Row> executeDistributed(Path csvPath, ChunkingResult chunkingResult, 
                                         PlanningResult planResult, CsvSchema schema) throws Exception {
        List<List<Row>> partialResults = new ArrayList<>();
        ResultSetMetaData perChunkMetadata = null;
        
        int totalChunks = chunkingResult.chunks().size();
        System.out.println("    Processing " + totalChunks + " chunks:");
        
        for (int i = 0; i < totalChunks; i++) {
            ChunkBoundary chunk = chunkingResult.chunks().get(i);
            long chunkStartTime = System.nanoTime();
            
            try (Connection conn = DriverManager.getConnection("jdbc:duckdb:")) {
                createTableFromSchema(conn, "input_table", schema);
                loadChunkIntoTable(conn, "input_table", csvPath, chunk, chunkingResult.headerBoundary());
                
                try (Statement stmt = conn.createStatement();
                     ResultSet rs = stmt.executeQuery(planResult.perChunkSql())) {
                    
                    if (perChunkMetadata == null) {
                        perChunkMetadata = rs.getMetaData();
                    }
                    
                    List<Row> chunkResult = extractRows(rs);
                    partialResults.add(chunkResult);
                    
                    long chunkEndTime = System.nanoTime();
                    long chunkDurationMs = (chunkEndTime - chunkStartTime) / 1_000_000;
                    
                    System.out.println("      Chunk " + (i + 1) + "/" + totalChunks + ": " + 
                                     chunkDurationMs + " ms (" + chunkResult.size() + " rows) - Partial result: " + chunkResult);
                }
            }
        }
        
        // Execute combine_sql
        System.out.println("    Combining results...");
        long combineStartTime = System.nanoTime();
        
        try (Connection conn = DriverManager.getConnection("jdbc:duckdb:")) {
            createPartialResultsTable(conn, partialResults, perChunkMetadata);
            
            try (Statement stmt = conn.createStatement();
                 ResultSet rs = stmt.executeQuery(planResult.combineSql())) {
                
                List<Row> finalResult = extractRows(rs);
                
                long combineEndTime = System.nanoTime();
                long combineDurationMs = (combineEndTime - combineStartTime) / 1_000_000;
                
                System.out.println("      Combine: " + combineDurationMs + " ms (" + 
                                 finalResult.size() + " rows)");
                
                return finalResult;
            }
        }
    }
    
    private void createTableFromSchema(Connection conn, String tableName, CsvSchema schema) throws SQLException {
        StringBuilder createTable = new StringBuilder("CREATE TEMP TABLE " + tableName + " (");
        List<ColumnDefinition> columns = schema.columns();
        
        for (int i = 0; i < columns.size(); i++) {
            if (i > 0) createTable.append(", ");
            createTable.append(columns.get(i).name()).append(" ").append(columns.get(i).type());
        }
        createTable.append(")");
        
        try (Statement stmt = conn.createStatement()) {
            stmt.execute(createTable.toString());
        }
    }
    
    private void loadCsvIntoTable(Connection conn, String tableName, Path csvPath) throws SQLException {
        String copyCommand = String.format(
            "COPY %s FROM '%s' (HEADER true, DELIMITER ',')",
            tableName,
            csvPath.toAbsolutePath().toString().replace("\\", "/")
        );
        
        try (Statement stmt = conn.createStatement()) {
            stmt.execute(copyCommand);
        }
    }
    
    private void loadChunkIntoTable(Connection conn, String tableName, Path csvPath,
                                ChunkBoundary chunk, ChunkBoundary headerBoundary) throws Exception {
        Path tempFile = Files.createTempFile("chunk_", ".csv");
        try {
            try (RandomAccessFile raf = new RandomAccessFile(csvPath.toFile(), "r");
                OutputStream out = Files.newOutputStream(tempFile)) {

                // Write header
                raf.seek(headerBoundary.startByte());
                long headerLen = headerBoundary.endByte() - headerBoundary.startByte();
                byte[] header = new byte[(int) headerLen];
                raf.readFully(header);
                out.write(header);
                if (header[header.length - 1] != '\n') out.write('\n');

                // Write chunk bytes
                raf.seek(chunk.startByte());
                long chunkLen = chunk.endByte() - chunk.startByte();
                byte[] chunkBytes = new byte[(int) chunkLen];
                raf.readFully(chunkBytes);
                out.write(chunkBytes);
            }

            String copyCmd = String.format(
                "COPY %s FROM '%s' (HEADER true, DELIMITER ',', ignore_errors true)",
                tableName,
                tempFile.toAbsolutePath().toString().replace("\\", "/")
            );
            try (Statement stmt = conn.createStatement()) {
                stmt.execute(copyCmd);
            }
        } finally {
            Files.deleteIfExists(tempFile);
        }
    }
    
    private List<Row> extractRows(ResultSet rs) throws SQLException {
        List<Row> rows = new ArrayList<>();
        ResultSetMetaData meta = rs.getMetaData();
        int columnCount = meta.getColumnCount();
        
        while (rs.next()) {
            List<Object> values = new ArrayList<>();
            for (int i = 1; i <= columnCount; i++) {
                values.add(rs.getObject(i));
            }
            rows.add(new Row(values));
        }
        
        return rows;
    }
    
    private boolean compareResults(List<Row> expected, List<Row> actual) {
        if (expected.size() != actual.size()) {
            return false;
        }
        
        List<Row> sortedExpected = new ArrayList<>(expected);
        List<Row> sortedActual = new ArrayList<>(actual);
        
        sortedExpected.sort((r1, r2) -> r1.toString().compareTo(r2.toString()));
        sortedActual.sort((r1, r2) -> r1.toString().compareTo(r2.toString()));
        
        for (int i = 0; i < sortedExpected.size(); i++) {
            if (!rowsEqual(sortedExpected.get(i), sortedActual.get(i))) {
                return false;
            }
        }
        
        return true;
    }
    
    private boolean rowsEqual(Row r1, Row r2) {
        if (r1.values.size() != r2.values.size()) {
            return false;
        }
        
        for (int i = 0; i < r1.values.size(); i++) {
            Object v1 = r1.values.get(i);
            Object v2 = r2.values.get(i);
            
            if (v1 instanceof Number && v2 instanceof Number) {
                double d1 = ((Number) v1).doubleValue();
                double d2 = ((Number) v2).doubleValue();
                
                if (Math.abs(d1 - d2) > 0.0001) {
                    return false;
                }
            } else if (v1 == null && v2 == null) {
                continue;
            } else if (v1 == null || v2 == null) {
                return false;
            } else if (!v1.equals(v2)) {
                return false;
            }
        }
        
        return true;
    }
    
    private void printResults(String label, List<Row> results, int maxRows) {
        if (!label.isEmpty()) {
            System.out.println("    " + label + ":");
        }
        
        int limit = Math.min(maxRows, results.size());
        for (int i = 0; i < limit; i++) {
            System.out.println("      " + results.get(i));
        }
        
        if (results.size() > limit) {
            System.out.println("      ... (" + (results.size() - limit) + " more rows)");
        }
    }
    
    private void createPartialResultsTable(Connection conn, List<List<Row>> partialResults, ResultSetMetaData metadata) throws SQLException {
        if (metadata == null || partialResults.isEmpty()) {
            return;
        }
        
        // Create table using metadata from per-chunk execution
        StringBuilder createTable = new StringBuilder("CREATE TEMP TABLE partial_results (");
        int columnCount = metadata.getColumnCount();
        for (int i = 1; i <= columnCount; i++) {
            if (i > 1) createTable.append(", ");
            createTable.append(metadata.getColumnName(i))
                       .append(" ")
                       .append(metadata.getColumnTypeName(i));
        }
        createTable.append(")");
        
        try (Statement stmt = conn.createStatement()) {
            stmt.execute(createTable.toString());
        }
        
        // Insert all partial results using batch insert for efficiency
        for (List<Row> partialResult : partialResults) {
            if (!partialResult.isEmpty()) {
                StringBuilder insert = new StringBuilder("INSERT INTO partial_results VALUES ");
                for (int rowIdx = 0; rowIdx < partialResult.size(); rowIdx++) {
                    if (rowIdx > 0) insert.append(", ");
                    Row row = partialResult.get(rowIdx);
                    insert.append("(");
                    for (int i = 0; i < row.values.size(); i++) {
                        if (i > 0) insert.append(", ");
                        Object value = row.values.get(i);
                        if (value instanceof String) {
                            insert.append("'").append(value.toString().replace("'", "''")).append("'");
                        } else if (value == null) {
                            insert.append("NULL");
                        } else {
                            insert.append(value);
                        }
                    }
                    insert.append(")");
                }
                
                try (Statement stmt = conn.createStatement()) {
                    stmt.execute(insert.toString());
                }
            }
        }
    }
    
    static class Row {
        final List<Object> values;
        
        Row(List<Object> values) {
            this.values = values;
        }
        
        @Override
        public String toString() {
            return values.toString();
        }
    }
}
