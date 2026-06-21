package com.amazon.aws.tray_app.source.query;

import com.amazon.aws.tray_app.source.query.QueryPlannerService;
import com.amazon.aws.tray_app.source.schema.ColumnDefinition;
import com.amazon.aws.tray_app.source.schema.CsvSchema;
import com.amazon.aws.tray_app.source.query.dto.PlanningRequest;
import com.amazon.aws.tray_app.source.query.dto.PlanningResult;
import com.amazon.aws.tray_app.source.query.validation.QueryValidatorService;
import net.jqwik.api.*;
import net.jqwik.api.constraints.IntRange;
import net.jqwik.api.lifecycle.BeforeProperty;

import java.sql.*;
import java.util.*;
import java.util.stream.Collectors;

import static org.assertj.core.api.Assertions.*;

/**
 * Property-based test for end-to-end distributed execution correctness.
 * 
 * Tests Property 31: Distributed execution correctness
 * - Generate random valid queries and datasets
 * - Execute on single machine vs distributed (per_chunk + combine)
 * - Compare results for equivalence
 * - Validates: Requirements 15.1, 15.2, 15.3, 15.4
 */
class DistributedExecutionCorrectnessTest {
    
    private final QueryPlannerService planner = new QueryPlannerService(
            new QueryValidatorService(), new AggregationRewriter(), true);
    
    // ========== Property 31: Distributed Execution Correctness ==========
    
    @Property(tries = 50) // Fewer iterations due to execution cost
    @Label("Property 31a: Simple SELECT distributed correctness")
    void simpleSelectDistributedCorrectness(
            @ForAll("csvDataset") CsvDataset dataset,
            @ForAll("simpleSelectQuery") String sql) throws Exception {
        
        PlanningRequest request = new PlanningRequest(sql, dataset.schema);
        PlanningResult result = planner.plan(request);
        
        // Execute on complete dataset (single machine)
        List<Row> expectedResult = executeSingleMachine(sql, dataset);
        
        // Execute distributed: per_chunk on chunks, then combine
        List<Row> actualResult = executeDistributed(result, dataset);
        
        // Compare results (order-independent for queries without ORDER BY)
        assertResultsEqual(expectedResult, actualResult, hasOrderBy(sql));
    }
    
    @Property(tries = 50)
    @Label("Property 31b: COUNT aggregation distributed correctness")
    void countAggregationDistributedCorrectness(
            @ForAll("csvDataset") CsvDataset dataset,
            @ForAll("countQuery") String sql) throws Exception {
        
        PlanningRequest request = new PlanningRequest(sql, dataset.schema);
        PlanningResult result = planner.plan(request);
        
        List<Row> expectedResult = executeSingleMachine(sql, dataset);
        List<Row> actualResult = executeDistributed(result, dataset);
        
        assertResultsEqual(expectedResult, actualResult, hasOrderBy(sql));
    }
    
    @Property(tries = 50)
    @Label("Property 31c: SUM aggregation distributed correctness")
    void sumAggregationDistributedCorrectness(
            @ForAll("csvDataset") CsvDataset dataset,
            @ForAll("sumQuery") String sql) throws Exception {
        
        PlanningRequest request = new PlanningRequest(sql, dataset.schema);
        PlanningResult result = planner.plan(request);
        
        List<Row> expectedResult = executeSingleMachine(sql, dataset);
        List<Row> actualResult = executeDistributed(result, dataset);
        
        assertResultsEqual(expectedResult, actualResult, hasOrderBy(sql));
    }
    
    @Property(tries = 50)
    @Label("Property 31d: AVG aggregation distributed correctness")
    void avgAggregationDistributedCorrectness(
            @ForAll("csvDataset") CsvDataset dataset,
            @ForAll("avgQuery") String sql) throws Exception {
        
        PlanningRequest request = new PlanningRequest(sql, dataset.schema);
        PlanningResult result = planner.plan(request);
        
        List<Row> expectedResult = executeSingleMachine(sql, dataset);
        List<Row> actualResult = executeDistributed(result, dataset);
        
        // AVG may have small floating-point differences
        assertResultsEqualWithTolerance(expectedResult, actualResult, hasOrderBy(sql), 0.0001);
    }
    
    @Property(tries = 50)
    @Label("Property 31e: MIN/MAX aggregation distributed correctness")
    void minMaxAggregationDistributedCorrectness(
            @ForAll("csvDataset") CsvDataset dataset,
            @ForAll("minMaxQuery") String sql) throws Exception {
        
        PlanningRequest request = new PlanningRequest(sql, dataset.schema);
        PlanningResult result = planner.plan(request);
        
        List<Row> expectedResult = executeSingleMachine(sql, dataset);
        List<Row> actualResult = executeDistributed(result, dataset);
        
        assertResultsEqual(expectedResult, actualResult, hasOrderBy(sql));
    }
    
    @Property(tries = 50)
    @Label("Property 31f: GROUP BY aggregation distributed correctness")
    void groupByAggregationDistributedCorrectness(
            @ForAll("csvDataset") CsvDataset dataset,
            @ForAll("groupByQuery") String sql) throws Exception {
        
        PlanningRequest request = new PlanningRequest(sql, dataset.schema);
        PlanningResult result = planner.plan(request);
        
        List<Row> expectedResult = executeSingleMachine(sql, dataset);
        List<Row> actualResult = executeDistributed(result, dataset);
        
        assertResultsEqual(expectedResult, actualResult, hasOrderBy(sql));
    }
    
    @Property(tries = 50)
    @Label("Property 31g: WHERE with aggregation distributed correctness")
    void whereWithAggregationDistributedCorrectness(
            @ForAll("csvDataset") CsvDataset dataset,
            @ForAll("whereAggregationQuery") String sql) throws Exception {
        
        PlanningRequest request = new PlanningRequest(sql, dataset.schema);
        PlanningResult result = planner.plan(request);
        
        List<Row> expectedResult = executeSingleMachine(sql, dataset);
        List<Row> actualResult = executeDistributed(result, dataset);
        
        assertResultsEqual(expectedResult, actualResult, hasOrderBy(sql));
    }
    
    @Property(tries = 50)
    @Label("Property 31h: ORDER BY distributed correctness")
    void orderByDistributedCorrectness(
            @ForAll("csvDataset") CsvDataset dataset,
            @ForAll("orderByQuery") String sql) throws Exception {
        
        PlanningRequest request = new PlanningRequest(sql, dataset.schema);
        PlanningResult result = planner.plan(request);
        
        List<Row> expectedResult = executeSingleMachine(sql, dataset);
        List<Row> actualResult = executeDistributed(result, dataset);
        
        // ORDER BY requires exact order match
        assertResultsEqual(expectedResult, actualResult, true);
    }
    
    @Property(tries = 50)
    @Label("Property 31i: Mixed aggregations distributed correctness")
    void mixedAggregationsDistributedCorrectness(
            @ForAll("csvDataset") CsvDataset dataset,
            @ForAll("mixedAggregationQuery") String sql) throws Exception {
        
        PlanningRequest request = new PlanningRequest(sql, dataset.schema);
        PlanningResult result = planner.plan(request);
        
        List<Row> expectedResult = executeSingleMachine(sql, dataset);
        List<Row> actualResult = executeDistributed(result, dataset);
        
        // Mixed aggregations may include AVG with floating-point differences
        assertResultsEqualWithTolerance(expectedResult, actualResult, hasOrderBy(sql), 0.0001);
    }
    
    // ========== Execution Methods ==========
    
    /**
     * Execute SQL on complete dataset (single machine).
     */
    private List<Row> executeSingleMachine(String sql, CsvDataset dataset) throws SQLException {
        try (Connection conn = DriverManager.getConnection("jdbc:duckdb:")) {
            // Create and populate table
            createAndPopulateTable(conn, "data", dataset);
            
            // Execute query
            try (Statement stmt = conn.createStatement();
                 ResultSet rs = stmt.executeQuery(sql)) {
                return extractRows(rs);
            }
        }
    }
    
    /**
     * Execute distributed: per_chunk on chunks, then combine.
     */
    private List<Row> executeDistributed(PlanningResult result, CsvDataset dataset) throws SQLException {
        List<List<Row>> partialResults = new ArrayList<>();
        
        // Split dataset into chunks
        List<CsvDataset> chunks = splitIntoChunks(dataset, 3); // 3 chunks
        
        // Execute per_chunk on each chunk and collect column metadata
        ResultSetMetaData perChunkMetadata = null;
        for (CsvDataset chunk : chunks) {
            try (Connection conn = DriverManager.getConnection("jdbc:duckdb:")) {
                createAndPopulateTable(conn, "input_table", chunk);
                
                try (Statement stmt = conn.createStatement();
                     ResultSet rs = stmt.executeQuery(result.perChunkSql())) {
                    if (perChunkMetadata == null) {
                        perChunkMetadata = rs.getMetaData();
                    }
                    partialResults.add(extractRows(rs));
                }
            }
        }
        
        // Execute combine on partial results
        try (Connection conn = DriverManager.getConnection("jdbc:duckdb:")) {
            createPartialResultsTable(conn, partialResults, perChunkMetadata);
            
            try (Statement stmt = conn.createStatement();
                 ResultSet rs = stmt.executeQuery(result.combineSql())) {
                return extractRows(rs);
            }
        }
    }
    
    /**
     * Create and populate a table with dataset.
     */
    private void createAndPopulateTable(Connection conn, String tableName, CsvDataset dataset) throws SQLException {
        // Create table
        StringBuilder createTable = new StringBuilder("CREATE TEMP TABLE " + tableName + " (");
        List<ColumnDefinition> columns = dataset.schema.columns();
        for (int i = 0; i < columns.size(); i++) {
            if (i > 0) createTable.append(", ");
            createTable.append(columns.get(i).name())
                       .append(" ")
                       .append(columns.get(i).type());
        }
        createTable.append(")");
        
        try (Statement stmt = conn.createStatement()) {
            stmt.execute(createTable.toString());
        }
        
        // Insert data
        if (!dataset.rows.isEmpty()) {
            StringBuilder insert = new StringBuilder("INSERT INTO " + tableName + " VALUES ");
            for (int i = 0; i < dataset.rows.size(); i++) {
                if (i > 0) insert.append(", ");
                insert.append("(");
                List<Object> row = dataset.rows.get(i);
                for (int j = 0; j < row.size(); j++) {
                    if (j > 0) insert.append(", ");
                    Object value = row.get(j);
                    if (value instanceof String) {
                        insert.append("'").append(value.toString().replace("'", "''")).append("'");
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
    
    /**
     * Create partial_results table from partial results using metadata.
     */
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
    
    /**
     * Extract rows from ResultSet.
     */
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
    
    /**
     * Split dataset into chunks.
     */
    private List<CsvDataset> splitIntoChunks(CsvDataset dataset, int numChunks) {
        List<CsvDataset> chunks = new ArrayList<>();
        int chunkSize = Math.max(1, dataset.rows.size() / numChunks);
        
        for (int i = 0; i < numChunks; i++) {
            int start = i * chunkSize;
            int end = (i == numChunks - 1) ? dataset.rows.size() : (i + 1) * chunkSize;
            
            if (start < dataset.rows.size()) {
                List<List<Object>> chunkRows = dataset.rows.subList(start, Math.min(end, dataset.rows.size()));
                chunks.add(new CsvDataset(dataset.schema, new ArrayList<>(chunkRows)));
            }
        }
        
        return chunks;
    }
    
    /**
     * Check if SQL has ORDER BY clause.
     */
    private boolean hasOrderBy(String sql) {
        return sql.toUpperCase().contains("ORDER BY");
    }
    
    /**
     * Assert results are equal (with optional order checking).
     */
    private void assertResultsEqual(List<Row> expected, List<Row> actual, boolean checkOrder) {
        assertThat(actual).hasSize(expected.size());
        
        if (checkOrder) {
            // Exact order match required
            for (int i = 0; i < expected.size(); i++) {
                assertRowsEqual(expected.get(i), actual.get(i), 0.0);
            }
        } else {
            // Order-independent comparison
            assertThat(actual).containsExactlyInAnyOrderElementsOf(expected);
        }
    }
    
    /**
     * Assert results are equal with floating-point tolerance.
     */
    private void assertResultsEqualWithTolerance(List<Row> expected, List<Row> actual, boolean checkOrder, double tolerance) {
        assertThat(actual).hasSize(expected.size());
        
        if (checkOrder) {
            // Exact order match required
            for (int i = 0; i < expected.size(); i++) {
                assertRowsEqual(expected.get(i), actual.get(i), tolerance);
            }
        } else {
            // Order-independent comparison with tolerance
            for (Row expectedRow : expected) {
                boolean found = false;
                for (Row actualRow : actual) {
                    if (rowsEqualWithTolerance(expectedRow, actualRow, tolerance)) {
                        found = true;
                        break;
                    }
                }
                assertThat(found).as("Expected row not found: " + expectedRow).isTrue();
            }
        }
    }
    
    /**
     * Assert two rows are equal with tolerance.
     */
    private void assertRowsEqual(Row expected, Row actual, double tolerance) {
        assertThat(actual.values).hasSize(expected.values.size());
        
        for (int i = 0; i < expected.values.size(); i++) {
            Object expectedValue = expected.values.get(i);
            Object actualValue = actual.values.get(i);
            
            // Handle numeric types with normalization
            if (expectedValue instanceof Number && actualValue instanceof Number) {
                double expectedDouble = ((Number) expectedValue).doubleValue();
                double actualDouble = ((Number) actualValue).doubleValue();
                
                if (tolerance > 0) {
                    assertThat(actualDouble).isCloseTo(expectedDouble, within(tolerance));
                } else {
                    // For integer types, compare as long to handle Integer/Long mismatches
                    if (isIntegerType(expectedValue) && isIntegerType(actualValue)) {
                        assertThat(((Number) actualValue).longValue()).isEqualTo(((Number) expectedValue).longValue());
                    } else {
                        assertThat(actualDouble).isEqualTo(expectedDouble);
                    }
                }
            } else {
                assertThat(actualValue).isEqualTo(expectedValue);
            }
        }
    }
    
    /**
     * Check if a value is an integer type (Integer, Long, Short, Byte).
     */
    private boolean isIntegerType(Object value) {
        return value instanceof Integer || value instanceof Long || 
               value instanceof Short || value instanceof Byte;
    }
    
    /**
     * Check if two rows are equal with tolerance.
     */
    private boolean rowsEqualWithTolerance(Row expected, Row actual, double tolerance) {
        if (expected.values.size() != actual.values.size()) {
            return false;
        }
        
        for (int i = 0; i < expected.values.size(); i++) {
            Object expectedValue = expected.values.get(i);
            Object actualValue = actual.values.get(i);
            
            // Handle numeric types
            if (expectedValue instanceof Number && actualValue instanceof Number) {
                double expectedDouble = ((Number) expectedValue).doubleValue();
                double actualDouble = ((Number) actualValue).doubleValue();
                
                // For integer types, compare as long to handle Integer/Long mismatches
                if (isIntegerType(expectedValue) && isIntegerType(actualValue)) {
                    if (((Number) expectedValue).longValue() != ((Number) actualValue).longValue()) {
                        return false;
                    }
                } else {
                    // For floating-point types, use tolerance
                    if (Math.abs(expectedDouble - actualDouble) > tolerance) {
                        return false;
                    }
                }
            } else if (!Objects.equals(expectedValue, actualValue)) {
                return false;
            }
        }
        
        return true;
    }
    
    // ========== Data Classes ==========
    
    /**
     * Represents a CSV dataset with schema and rows.
     */
    static class CsvDataset {
        final CsvSchema schema;
        final List<List<Object>> rows;
        
        CsvDataset(CsvSchema schema, List<List<Object>> rows) {
            this.schema = schema;
            this.rows = rows;
        }
    }
    
    /**
     * Represents a single row of data.
     */
    static class Row {
        final List<Object> values;
        
        Row(List<Object> values) {
            this.values = values;
        }
        
        @Override
        public boolean equals(Object o) {
            if (this == o) return true;
            if (o == null || getClass() != o.getClass()) return false;
            Row row = (Row) o;
            
            if (values.size() != row.values.size()) return false;
            
            // Compare values with type normalization
            for (int i = 0; i < values.size(); i++) {
                if (!valuesEqual(values.get(i), row.values.get(i))) {
                    return false;
                }
            }
            return true;
        }
        
        private boolean valuesEqual(Object v1, Object v2) {
            if (v1 == v2) return true;
            if (v1 == null || v2 == null) return false;
            
            // Normalize numeric types
            if (v1 instanceof Number && v2 instanceof Number) {
                // Compare as doubles for numeric equality with tolerance
                double d1 = ((Number) v1).doubleValue();
                double d2 = ((Number) v2).doubleValue();
                // Use relative tolerance for better handling of different magnitudes
                double tolerance = Math.max(Math.abs(d1), Math.abs(d2)) * 0.0001 + 0.0001;
                return Math.abs(d1 - d2) < tolerance;
            }
            
            return v1.equals(v2);
        }
        
        @Override
        public int hashCode() {
            // Normalize values for hashing
            List<Object> normalized = new ArrayList<>();
            for (Object v : values) {
                if (v instanceof Number) {
                    normalized.add(((Number) v).doubleValue());
                } else {
                    normalized.add(v);
                }
            }
            return Objects.hash(normalized);
        }
        
        @Override
        public String toString() {
            return "Row" + values;
        }
    }
    
    // ========== Arbitraries ==========
    
    @Provide
    Arbitrary<CsvDataset> csvDataset() {
        CsvSchema schema = new CsvSchema(List.of(
            new ColumnDefinition("id", "INTEGER"),
            new ColumnDefinition("category", "VARCHAR"),
            new ColumnDefinition("value", "DOUBLE"),
            new ColumnDefinition("quantity", "INTEGER")
        ));
        
        return Arbitraries.integers().between(10, 50).flatMap(numRows -> {
            List<List<Object>> rows = new ArrayList<>();
            for (int i = 0; i < numRows; i++) {
                rows.add(List.of(
                    i + 1,                                    // id
                    "cat" + ((i % 3) + 1),                   // category (cat1, cat2, cat3)
                    Math.round((10.0 + (i % 20)) * 100.0) / 100.0,  // value
                    (i % 10) + 1                             // quantity
                ));
            }
            return Arbitraries.just(new CsvDataset(schema, rows));
        });
    }
    
    @Provide
    Arbitrary<String> simpleSelectQuery() {
        return Arbitraries.of(
            "SELECT id, category FROM data",
            "SELECT id, value FROM data",
            "SELECT category, quantity FROM data",
            "SELECT id, category, value FROM data WHERE value > 15",
            "SELECT id, quantity FROM data WHERE category = 'cat1'",
            "SELECT * FROM data WHERE id > 5"
        );
    }
    
    @Provide
    Arbitrary<String> countQuery() {
        return Arbitraries.of(
            "SELECT COUNT(*) FROM data",
            "SELECT COUNT(id) FROM data",
            "SELECT COUNT(value) FROM data WHERE value > 15",
            "SELECT COUNT(*) FROM data WHERE category = 'cat1'"
        );
    }
    
    @Provide
    Arbitrary<String> sumQuery() {
        return Arbitraries.of(
            "SELECT SUM(value) FROM data",
            "SELECT SUM(quantity) FROM data",
            "SELECT SUM(value) FROM data WHERE value > 15",
            "SELECT SUM(quantity) FROM data WHERE category = 'cat2'"
        );
    }
    
    @Provide
    Arbitrary<String> avgQuery() {
        return Arbitraries.of(
            "SELECT AVG(value) FROM data",
            "SELECT AVG(quantity) FROM data",
            "SELECT AVG(value) FROM data WHERE value > 15",
            "SELECT AVG(quantity) FROM data WHERE category = 'cat1'"
        );
    }
    
    @Provide
    Arbitrary<String> minMaxQuery() {
        return Arbitraries.of(
            "SELECT MIN(value) FROM data",
            "SELECT MAX(value) FROM data",
            "SELECT MIN(quantity), MAX(quantity) FROM data",
            "SELECT MIN(value), MAX(value) FROM data WHERE category = 'cat1'"
        );
    }
    
    @Provide
    Arbitrary<String> groupByQuery() {
        return Arbitraries.of(
            "SELECT category, COUNT(*) FROM data GROUP BY category",
            "SELECT category, SUM(value) FROM data GROUP BY category",
            "SELECT category, AVG(value) FROM data GROUP BY category",
            "SELECT category, MIN(value), MAX(value) FROM data GROUP BY category",
            "SELECT category, COUNT(*), SUM(quantity) FROM data GROUP BY category"
        );
    }
    
    @Provide
    Arbitrary<String> whereAggregationQuery() {
        return Arbitraries.of(
            "SELECT COUNT(*) FROM data WHERE value > 15",
            "SELECT SUM(value) FROM data WHERE category = 'cat1'",
            "SELECT AVG(quantity) FROM data WHERE value > 20",
            "SELECT category, COUNT(*) FROM data WHERE value > 15 GROUP BY category",
            "SELECT category, SUM(value) FROM data WHERE quantity > 5 GROUP BY category"
        );
    }
    
    @Provide
    Arbitrary<String> orderByQuery() {
        return Arbitraries.of(
            "SELECT id, value FROM data ORDER BY value, id",
            "SELECT id, value FROM data ORDER BY value DESC, id",
            "SELECT id, category, value FROM data ORDER BY category, value, id",
            "SELECT category, COUNT(*) FROM data GROUP BY category ORDER BY category",
            "SELECT category, SUM(value) FROM data GROUP BY category ORDER BY category"
        );
    }
    
    @Provide
    Arbitrary<String> mixedAggregationQuery() {
        return Arbitraries.of(
            "SELECT COUNT(*), SUM(value), AVG(value) FROM data",
            "SELECT MIN(value), MAX(value), AVG(value) FROM data",
            "SELECT category, COUNT(*), SUM(value), AVG(quantity) FROM data GROUP BY category",
            "SELECT category, MIN(value), MAX(value), SUM(quantity) FROM data GROUP BY category",
            "SELECT category, COUNT(*), AVG(value) FROM data WHERE value > 15 GROUP BY category"
        );
    }
}
