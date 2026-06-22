package com.amazon.aws.tray_app.source.query;

import com.amazon.aws.tray_app.source.query.QueryPlannerService;
import com.amazon.aws.tray_app.source.schema.ColumnDefinition;
import com.amazon.aws.tray_app.source.schema.CsvSchema;
import com.amazon.aws.tray_app.source.query.dto.PlanningRequest;
import com.amazon.aws.tray_app.source.query.dto.PlanningResult;
import com.amazon.aws.tray_app.source.query.exception.InvalidSqlException;
import com.amazon.aws.tray_app.source.query.exception.NonParallelizableException;
import com.amazon.aws.tray_app.source.query.validation.QueryValidatorService;
import com.amazon.aws.tray_app.source.schema.SchemaValidationException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.*;

/**
 * Unit tests for QueryPlannerService.
 * 
 * Tests specific examples and edge cases for:
 * - Simple SELECT transformation
 * - Aggregation transformation (COUNT, SUM, AVG, MIN, MAX)
 * - Clause placement (WHERE, GROUP BY, ORDER BY)
 * - Alias handling
 * - Error cases
 */
class QueryPlannerServiceTest {
    
    private QueryPlannerService planner;
    private CsvSchema schema;
    
    @BeforeEach
    void setUp() {
        planner = new QueryPlannerService(new QueryValidatorService(), new AggregationRewriter(), true);
        
        // Create a standard test schema
        schema = new CsvSchema(List.of(
            new ColumnDefinition("id", "INTEGER"),
            new ColumnDefinition("name", "VARCHAR"),
            new ColumnDefinition("region", "VARCHAR"),
            new ColumnDefinition("sales", "DOUBLE"),
            new ColumnDefinition("quantity", "INTEGER"),
            new ColumnDefinition("profit", "DOUBLE")
        ));
    }
    
    // ========== Simple SELECT Tests ==========
    
    @Test
    void testSimpleSelectAllColumns() throws Exception {
        String sql = "SELECT * FROM data";
        PlanningRequest request = new PlanningRequest(sql, schema);
        
        PlanningResult result = planner.plan(request);
        
        // Per-chunk should have SELECT * FROM input_table
        assertThat(result.perChunkSql()).containsIgnoringCase("SELECT *");
        assertThat(result.perChunkSql()).containsIgnoringCase("FROM input_table");
        
        // Combine should have SELECT * FROM partial_results
        assertThat(result.combineSql()).containsIgnoringCase("SELECT *");
        assertThat(result.combineSql()).containsIgnoringCase("FROM partial_results");
    }
    
    @Test
    void testSimpleSelectSpecificColumns() throws Exception {
        String sql = "SELECT name, region, sales FROM data";
        PlanningRequest request = new PlanningRequest(sql, schema);
        
        PlanningResult result = planner.plan(request);
        
        // Per-chunk should preserve column list
        assertThat(result.perChunkSql()).containsIgnoringCase("name");
        assertThat(result.perChunkSql()).containsIgnoringCase("region");
        assertThat(result.perChunkSql()).containsIgnoringCase("sales");
        assertThat(result.perChunkSql()).containsIgnoringCase("FROM input_table");
        
        // Combine should use SELECT *
        assertThat(result.combineSql()).containsIgnoringCase("SELECT *");
        assertThat(result.combineSql()).containsIgnoringCase("FROM partial_results");
    }
    
    @Test
    void testSimpleSelectWithAlias() throws Exception {
        String sql = "SELECT name AS customer_name, sales AS revenue FROM data";
        PlanningRequest request = new PlanningRequest(sql, schema);
        
        PlanningResult result = planner.plan(request);
        
        // Per-chunk should preserve aliases
        assertThat(result.perChunkSql()).containsIgnoringCase("AS customer_name");
        assertThat(result.perChunkSql()).containsIgnoringCase("AS revenue");
    }
    
    // ========== Aggregation Tests - COUNT ==========
    
    @Test
    void testCountStar() throws Exception {
        String sql = "SELECT COUNT(*) FROM data";
        PlanningRequest request = new PlanningRequest(sql, schema);
        
        PlanningResult result = planner.plan(request);
        
        // Per-chunk should have COUNT(*)
        assertThat(result.perChunkSql()).containsIgnoringCase("COUNT(*)");
        assertThat(result.perChunkSql()).containsIgnoringCase("FROM input_table");
        
        // Combine should have SUM
        assertThat(result.combineSql()).containsIgnoringCase("SUM");
        assertThat(result.combineSql()).containsIgnoringCase("FROM partial_results");
    }
    
    @Test
    void testCountColumn() throws Exception {
        String sql = "SELECT COUNT(sales) AS total_count FROM data";
        PlanningRequest request = new PlanningRequest(sql, schema);
        
        PlanningResult result = planner.plan(request);
        
        // Per-chunk should have COUNT(sales)
        assertThat(result.perChunkSql()).containsIgnoringCase("COUNT");
        assertThat(result.perChunkSql()).containsIgnoringCase("sales");
        
        // Combine should sum the counts
        assertThat(result.combineSql()).containsIgnoringCase("SUM");
        assertThat(result.combineSql()).containsIgnoringCase("total_count");
    }
    
    @Test
    void testCountWithGroupBy() throws Exception {
        String sql = "SELECT region, COUNT(*) AS cnt FROM data GROUP BY region";
        PlanningRequest request = new PlanningRequest(sql, schema);
        
        PlanningResult result = planner.plan(request);
        
        // Per-chunk should have region, COUNT(*), GROUP BY region
        assertThat(result.perChunkSql()).containsIgnoringCase("region");
        assertThat(result.perChunkSql()).containsIgnoringCase("COUNT(*)");
        assertThat(result.perChunkSql()).containsIgnoringCase("GROUP BY");
        
        // Combine should have region, SUM(cnt), GROUP BY region
        assertThat(result.combineSql()).containsIgnoringCase("region");
        assertThat(result.combineSql()).containsIgnoringCase("SUM");
        assertThat(result.combineSql()).containsIgnoringCase("GROUP BY");
    }
    
    // ========== Aggregation Tests - SUM ==========
    
    @Test
    void testSum() throws Exception {
        String sql = "SELECT SUM(sales) AS total_sales FROM data";
        PlanningRequest request = new PlanningRequest(sql, schema);
        
        PlanningResult result = planner.plan(request);
        
        // Per-chunk should have SUM(sales)
        assertThat(result.perChunkSql()).containsIgnoringCase("SUM");
        assertThat(result.perChunkSql()).containsIgnoringCase("sales");
        
        // Combine should have SUM of the partial sums
        assertThat(result.combineSql()).containsIgnoringCase("SUM");
        assertThat(result.combineSql()).containsIgnoringCase("total_sales");
    }
    
    @Test
    void testSumWithGroupBy() throws Exception {
        String sql = "SELECT region, SUM(sales) AS total FROM data GROUP BY region";
        PlanningRequest request = new PlanningRequest(sql, schema);
        
        PlanningResult result = planner.plan(request);
        
        // Per-chunk should have region first, then SUM
        String perChunkSql = result.perChunkSql();
        assertThat(perChunkSql).containsIgnoringCase("region");
        assertThat(perChunkSql).containsIgnoringCase("SUM");
        assertThat(perChunkSql).containsIgnoringCase("GROUP BY region");
        
        // Combine should also have region, SUM, GROUP BY
        String combineSql = result.combineSql();
        assertThat(combineSql).containsIgnoringCase("region");
        assertThat(combineSql).containsIgnoringCase("SUM");
        assertThat(combineSql).containsIgnoringCase("GROUP BY region");
    }
    
    @Test
    void testMultipleSums() throws Exception {
        String sql = "SELECT SUM(sales) AS total_sales, SUM(profit) AS total_profit FROM data";
        PlanningRequest request = new PlanningRequest(sql, schema);
        
        PlanningResult result = planner.plan(request);
        
        // Per-chunk should have both SUMs
        assertThat(result.perChunkSql()).containsIgnoringCase("SUM");
        assertThat(result.perChunkSql()).containsIgnoringCase("sales");
        assertThat(result.perChunkSql()).containsIgnoringCase("profit");
        
        // Combine should sum both
        assertThat(result.combineSql()).containsIgnoringCase("SUM");
    }
    
    // ========== Aggregation Tests - AVG ==========
    
    @Test
    void testAvg() throws Exception {
        String sql = "SELECT AVG(sales) AS avg_sales FROM data";
        PlanningRequest request = new PlanningRequest(sql, schema);
        
        PlanningResult result = planner.plan(request);
        
        // Per-chunk should have SUM and COUNT
        assertThat(result.perChunkSql()).containsIgnoringCase("SUM");
        assertThat(result.perChunkSql()).containsIgnoringCase("COUNT");
        assertThat(result.perChunkSql()).containsIgnoringCase("sales");
        
        // Combine should have SUM/SUM (division)
        assertThat(result.combineSql()).containsIgnoringCase("SUM");
        assertThat(result.combineSql()).contains("/");
    }
    
    @Test
    void testAvgWithGroupBy() throws Exception {
        String sql = "SELECT region, AVG(sales) AS avg_sales FROM data GROUP BY region";
        PlanningRequest request = new PlanningRequest(sql, schema);
        
        PlanningResult result = planner.plan(request);
        
        // Per-chunk should have region, SUM(sales), COUNT(sales), GROUP BY
        String perChunkSql = result.perChunkSql();
        assertThat(perChunkSql).containsIgnoringCase("region");
        assertThat(perChunkSql).containsIgnoringCase("SUM");
        assertThat(perChunkSql).containsIgnoringCase("COUNT");
        assertThat(perChunkSql).containsIgnoringCase("GROUP BY");
        
        // Combine should compute average from sums
        String combineSql = result.combineSql();
        assertThat(combineSql).containsIgnoringCase("region");
        assertThat(combineSql).containsIgnoringCase("SUM");
        assertThat(combineSql).contains("/");
        assertThat(combineSql).containsIgnoringCase("GROUP BY");
    }
    
    @Test
    void testMultipleAvg() throws Exception {
        String sql = "SELECT AVG(sales) AS avg_sales, AVG(profit) AS avg_profit FROM data";
        PlanningRequest request = new PlanningRequest(sql, schema);
        
        PlanningResult result = planner.plan(request);
        
        // Per-chunk should have SUM and COUNT for both columns
        String perChunkSql = result.perChunkSql();
        assertThat(perChunkSql).containsIgnoringCase("SUM");
        assertThat(perChunkSql).containsIgnoringCase("COUNT");
        assertThat(perChunkSql).containsIgnoringCase("sales");
        assertThat(perChunkSql).containsIgnoringCase("profit");
        
        // Combine should compute both averages
        String combineSql = result.combineSql();
        assertThat(combineSql).containsIgnoringCase("SUM");
        assertThat(combineSql).contains("/");
    }
    
    // ========== Aggregation Tests - MIN/MAX ==========
    
    @Test
    void testMin() throws Exception {
        String sql = "SELECT MIN(sales) AS min_sales FROM data";
        PlanningRequest request = new PlanningRequest(sql, schema);
        
        PlanningResult result = planner.plan(request);
        
        // Per-chunk should have MIN
        assertThat(result.perChunkSql()).containsIgnoringCase("MIN");
        assertThat(result.perChunkSql()).containsIgnoringCase("sales");
        
        // Combine should have MIN of the partial mins
        assertThat(result.combineSql()).containsIgnoringCase("MIN");
    }
    
    @Test
    void testMax() throws Exception {
        String sql = "SELECT MAX(profit) AS max_profit FROM data";
        PlanningRequest request = new PlanningRequest(sql, schema);
        
        PlanningResult result = planner.plan(request);
        
        // Per-chunk should have MAX
        assertThat(result.perChunkSql()).containsIgnoringCase("MAX");
        assertThat(result.perChunkSql()).containsIgnoringCase("profit");
        
        // Combine should have MAX of the partial maxes
        assertThat(result.combineSql()).containsIgnoringCase("MAX");
    }
    
    @Test
    void testMinMaxWithGroupBy() throws Exception {
        String sql = "SELECT region, MIN(sales) AS min_sales, MAX(sales) AS max_sales FROM data GROUP BY region";
        PlanningRequest request = new PlanningRequest(sql, schema);
        
        PlanningResult result = planner.plan(request);
        
        // Per-chunk should have region, MIN, MAX, GROUP BY
        String perChunkSql = result.perChunkSql();
        assertThat(perChunkSql).containsIgnoringCase("region");
        assertThat(perChunkSql).containsIgnoringCase("MIN");
        assertThat(perChunkSql).containsIgnoringCase("MAX");
        assertThat(perChunkSql).containsIgnoringCase("GROUP BY");
        
        // Combine should have region, MIN, MAX, GROUP BY
        String combineSql = result.combineSql();
        assertThat(combineSql).containsIgnoringCase("region");
        assertThat(combineSql).containsIgnoringCase("MIN");
        assertThat(combineSql).containsIgnoringCase("MAX");
        assertThat(combineSql).containsIgnoringCase("GROUP BY");
    }
    
    // ========== Mixed Aggregation Tests ==========
    
    @Test
    void testMixedAggregations() throws Exception {
        String sql = "SELECT COUNT(*) AS cnt, SUM(sales) AS total, AVG(profit) AS avg_profit FROM data";
        PlanningRequest request = new PlanningRequest(sql, schema);
        
        PlanningResult result = planner.plan(request);
        
        // Per-chunk should have COUNT, SUM, SUM+COUNT for AVG
        String perChunkSql = result.perChunkSql();
        assertThat(perChunkSql).containsIgnoringCase("COUNT");
        assertThat(perChunkSql).containsIgnoringCase("SUM");
        
        // Combine should merge all aggregations
        String combineSql = result.combineSql();
        assertThat(combineSql).containsIgnoringCase("SUM");
    }
    
    @Test
    void testMixedAggregationsWithGroupBy() throws Exception {
        String sql = "SELECT region, COUNT(*) AS cnt, SUM(sales) AS total, AVG(profit) AS avg_profit, MIN(quantity) AS min_qty, MAX(quantity) AS max_qty FROM data GROUP BY region";
        PlanningRequest request = new PlanningRequest(sql, schema);
        
        PlanningResult result = planner.plan(request);
        
        // Per-chunk should have all aggregations
        String perChunkSql = result.perChunkSql();
        assertThat(perChunkSql).containsIgnoringCase("region");
        assertThat(perChunkSql).containsIgnoringCase("COUNT");
        assertThat(perChunkSql).containsIgnoringCase("SUM");
        assertThat(perChunkSql).containsIgnoringCase("MIN");
        assertThat(perChunkSql).containsIgnoringCase("MAX");
        assertThat(perChunkSql).containsIgnoringCase("GROUP BY");
        
        // Combine should merge all
        String combineSql = result.combineSql();
        assertThat(combineSql).containsIgnoringCase("region");
        assertThat(combineSql).containsIgnoringCase("SUM");
        assertThat(combineSql).containsIgnoringCase("MIN");
        assertThat(combineSql).containsIgnoringCase("MAX");
        assertThat(combineSql).containsIgnoringCase("GROUP BY");
    }
    
    // ========== WHERE Clause Tests ==========
    
    @Test
    void testWhereClauseInPerChunkOnly() throws Exception {
        String sql = "SELECT * FROM data WHERE sales > 1000";
        PlanningRequest request = new PlanningRequest(sql, schema);
        
        PlanningResult result = planner.plan(request);
        
        // Per-chunk should have WHERE
        assertThat(result.perChunkSql()).containsIgnoringCase("WHERE");
        assertThat(result.perChunkSql()).containsIgnoringCase("sales > 1000");
        
        // Combine should NOT have WHERE
        assertThat(result.combineSql()).doesNotContainIgnoringCase("WHERE sales");
    }
    
    @Test
    void testWhereWithAggregation() throws Exception {
        String sql = "SELECT region, SUM(sales) AS total FROM data WHERE quantity > 10 GROUP BY region";
        PlanningRequest request = new PlanningRequest(sql, schema);
        
        PlanningResult result = planner.plan(request);
        
        // Per-chunk should have WHERE
        assertThat(result.perChunkSql()).containsIgnoringCase("WHERE");
        assertThat(result.perChunkSql()).containsIgnoringCase("quantity > 10");
        
        // Combine should NOT have WHERE
        String combineSql = result.combineSql();
        int fromIndex = combineSql.toUpperCase().indexOf("FROM");
        if (fromIndex >= 0) {
            String afterFrom = combineSql.substring(fromIndex);
            assertThat(afterFrom).doesNotContainIgnoringCase("WHERE quantity");
        }
    }
    
    @Test
    void testComplexWhereClause() throws Exception {
        String sql = "SELECT * FROM data WHERE sales > 1000 AND region = 'North' OR profit < 100";
        PlanningRequest request = new PlanningRequest(sql, schema);
        
        PlanningResult result = planner.plan(request);
        
        // Per-chunk should preserve the entire WHERE clause
        assertThat(result.perChunkSql()).containsIgnoringCase("WHERE");
        assertThat(result.perChunkSql()).containsIgnoringCase("AND");
        assertThat(result.perChunkSql()).containsIgnoringCase("OR");
    }
    
    // ========== GROUP BY Tests ==========
    
    @Test
    void testGroupByInBothQueries() throws Exception {
        String sql = "SELECT region, COUNT(*) FROM data GROUP BY region";
        PlanningRequest request = new PlanningRequest(sql, schema);
        
        PlanningResult result = planner.plan(request);
        
        // Both queries should have GROUP BY
        assertThat(result.perChunkSql()).containsIgnoringCase("GROUP BY region");
        assertThat(result.combineSql()).containsIgnoringCase("GROUP BY region");
    }
    
    @Test
    void testMultipleGroupByColumns() throws Exception {
        String sql = "SELECT region, name, SUM(sales) FROM data GROUP BY region, name";
        PlanningRequest request = new PlanningRequest(sql, schema);
        
        PlanningResult result = planner.plan(request);
        
        // Both queries should have both grouping columns
        assertThat(result.perChunkSql()).containsIgnoringCase("region");
        assertThat(result.perChunkSql()).containsIgnoringCase("name");
        assertThat(result.perChunkSql()).containsIgnoringCase("GROUP BY");
        
        assertThat(result.combineSql()).containsIgnoringCase("region");
        assertThat(result.combineSql()).containsIgnoringCase("name");
        assertThat(result.combineSql()).containsIgnoringCase("GROUP BY");
    }
    
    // ========== ORDER BY Tests ==========
    
    @Test
    void testOrderByInCombineOnly() throws Exception {
        String sql = "SELECT * FROM data ORDER BY sales";
        PlanningRequest request = new PlanningRequest(sql, schema);
        
        PlanningResult result = planner.plan(request);
        
        // With presorting enabled, per-chunk also gets ORDER BY
        assertThat(result.perChunkSql()).containsIgnoringCase("ORDER BY");
        
        // Combine should have ORDER BY
        assertThat(result.combineSql()).containsIgnoringCase("ORDER BY");
        assertThat(result.combineSql()).containsIgnoringCase("sales");
    }
    
    @Test
    void testOrderByWithDirection() throws Exception {
        String sql = "SELECT region, SUM(sales) AS total FROM data GROUP BY region ORDER BY region DESC";
        PlanningRequest request = new PlanningRequest(sql, schema);
        
        PlanningResult result = planner.plan(request);
        
        // With presorting enabled, per-chunk also gets ORDER BY
        assertThat(result.perChunkSql()).containsIgnoringCase("ORDER BY");
        
        // Combine should have ORDER BY with DESC
        assertThat(result.combineSql()).containsIgnoringCase("ORDER BY");
        assertThat(result.combineSql()).containsIgnoringCase("DESC");
    }
    
    @Test
    void testMultipleOrderByColumns() throws Exception {
        String sql = "SELECT region, name FROM data ORDER BY region ASC, name DESC";
        PlanningRequest request = new PlanningRequest(sql, schema);
        
        PlanningResult result = planner.plan(request);
        
        // Combine should have ORDER BY with both columns
        String combineSql = result.combineSql();
        assertThat(combineSql).containsIgnoringCase("ORDER BY");
        assertThat(combineSql).containsIgnoringCase("region");
        assertThat(combineSql).containsIgnoringCase("name");
        assertThat(combineSql).containsIgnoringCase("DESC");
    }
    
    // ========== Alias Handling Tests ==========
    
    @Test
    void testAliasPreservation() throws Exception {
        String sql = "SELECT name AS customer, sales AS revenue FROM data";
        PlanningRequest request = new PlanningRequest(sql, schema);
        
        PlanningResult result = planner.plan(request);
        
        // Per-chunk should preserve aliases
        assertThat(result.perChunkSql()).containsIgnoringCase("AS customer");
        assertThat(result.perChunkSql()).containsIgnoringCase("AS revenue");
    }
    
    @Test
    void testAggregationAliasPreservation() throws Exception {
        String sql = "SELECT region, COUNT(*) AS total_count, SUM(sales) AS total_sales FROM data GROUP BY region";
        PlanningRequest request = new PlanningRequest(sql, schema);
        
        PlanningResult result = planner.plan(request);
        
        // Combine should reference the aliases
        assertThat(result.combineSql()).containsIgnoringCase("total_count");
        assertThat(result.combineSql()).containsIgnoringCase("total_sales");
    }
    
    // ========== Error Case Tests ==========
    
    @Test
    void testInvalidSqlSyntax() {
        String sql = "SELCT * FROM data"; // Typo
        PlanningRequest request = new PlanningRequest(sql, schema);
        
        assertThatThrownBy(() -> planner.plan(request))
            .isInstanceOf(InvalidSqlException.class)
            .hasMessageContaining("parse");
    }
    
    @Test
    void testLimitNotSupported() {
        String sql = "SELECT * FROM data LIMIT 10";
        PlanningRequest request = new PlanningRequest(sql, schema);
        
        assertThatThrownBy(() -> planner.plan(request))
            .isInstanceOf(NonParallelizableException.class)
            .hasMessageContaining("LIMIT");
    }
    
    @Test
    void testOffsetNotSupported() {
        String sql = "SELECT * FROM data OFFSET 5";
        PlanningRequest request = new PlanningRequest(sql, schema);
        
        assertThatThrownBy(() -> planner.plan(request))
            .isInstanceOf(NonParallelizableException.class)
            .hasMessageContaining("OFFSET");
    }
    
    @Test
    void testWindowFunctionNotSupported() {
        String sql = "SELECT name, ROW_NUMBER() OVER (ORDER BY sales) FROM data";
        PlanningRequest request = new PlanningRequest(sql, schema);
        
        assertThatThrownBy(() -> planner.plan(request))
            .isInstanceOf(NonParallelizableException.class)
            .hasMessageContaining("Window function");
    }
    
    @Test
    void testDistinctWithoutGroupByNotSupported() {
        String sql = "SELECT DISTINCT region FROM data";
        PlanningRequest request = new PlanningRequest(sql, schema);
        
        assertThatThrownBy(() -> planner.plan(request))
            .isInstanceOf(NonParallelizableException.class)
            .hasMessageContaining("DISTINCT");
    }
    
    @Test
    void testSubqueryNotSupported() {
        String sql = "SELECT * FROM (SELECT region FROM data) AS sub";
        PlanningRequest request = new PlanningRequest(sql, schema);
        
        assertThatThrownBy(() -> planner.plan(request))
            .isInstanceOf(NonParallelizableException.class)
            .hasMessageContaining("Subquer");
    }
    
    @Test
    void testInvalidColumnReference() {
        String sql = "SELECT nonexistent_column FROM data";
        PlanningRequest request = new PlanningRequest(sql, schema);
        
        assertThatThrownBy(() -> planner.plan(request))
            .satisfiesAnyOf(
                ex -> assertThat(ex).isInstanceOf(SchemaValidationException.class),
                ex -> assertThat(ex).isInstanceOf(InvalidSqlException.class)
            );
    }

    @Test
    void testAggregationOnTextColumnReturnsHumanReadableError() {
        String sql = "SELECT AVG(name) AS avg_name FROM data";
        PlanningRequest request = new PlanningRequest(sql, schema);

        assertThatThrownBy(() -> planner.plan(request))
            .isInstanceOf(InvalidSqlException.class)
            .hasMessageContaining("Average is not supported for column 'name'")
            .hasMessageContaining("Choose a numeric column")
            .hasMessageNotContaining("Binder Error");
    }
    
    @Test
    void testNullSql() {
        PlanningRequest request = new PlanningRequest(null, schema);
        
        assertThatThrownBy(() -> planner.plan(request))
            .isInstanceOf(Exception.class);
    }
    
    @Test
    void testEmptySql() {
        PlanningRequest request = new PlanningRequest("", schema);
        
        assertThatThrownBy(() -> planner.plan(request))
            .isInstanceOf(Exception.class);
    }
    
    // ========== Complex Integration Tests ==========
    
    @Test
    void testCompleteQueryWithAllClauses() throws Exception {
        String sql = "SELECT region, AVG(sales) AS avg_sales, COUNT(*) AS cnt " +
                     "FROM data " +
                     "WHERE quantity > 5 " +
                     "GROUP BY region " +
                     "ORDER BY region DESC";
        
        PlanningRequest request = new PlanningRequest(sql, schema);
        PlanningResult result = planner.plan(request);
        
        // Per-chunk: region, SUM+COUNT for AVG, COUNT for cnt, WHERE, GROUP BY
        String perChunkSql = result.perChunkSql();
        assertThat(perChunkSql).containsIgnoringCase("region");
        assertThat(perChunkSql).containsIgnoringCase("SUM");
        assertThat(perChunkSql).containsIgnoringCase("COUNT");
        assertThat(perChunkSql).containsIgnoringCase("WHERE");
        assertThat(perChunkSql).containsIgnoringCase("quantity > 5");
        assertThat(perChunkSql).containsIgnoringCase("GROUP BY");
        assertThat(perChunkSql).containsIgnoringCase("ORDER BY");
        
        // Combine: region, AVG computation, SUM for cnt, GROUP BY, ORDER BY, no WHERE
        String combineSql = result.combineSql();
        assertThat(combineSql).containsIgnoringCase("region");
        assertThat(combineSql).containsIgnoringCase("SUM");
        assertThat(combineSql).contains("/");
        assertThat(combineSql).containsIgnoringCase("GROUP BY");
        assertThat(combineSql).containsIgnoringCase("ORDER BY");
        assertThat(combineSql).containsIgnoringCase("DESC");
        assertThat(combineSql).doesNotContainIgnoringCase("WHERE quantity");
    }
    
    @Test
    void testMultipleAggregationsMultipleGroupBy() throws Exception {
        String sql = "SELECT region, name, " +
                     "COUNT(*) AS cnt, " +
                     "SUM(sales) AS total_sales, " +
                     "AVG(profit) AS avg_profit, " +
                     "MIN(quantity) AS min_qty, " +
                     "MAX(quantity) AS max_qty " +
                     "FROM data " +
                     "WHERE sales > 100 " +
                     "GROUP BY region, name " +
                     "ORDER BY region, name DESC";
        
        PlanningRequest request = new PlanningRequest(sql, schema);
        PlanningResult result = planner.plan(request);
        
        // Verify per-chunk has all components
        String perChunkSql = result.perChunkSql();
        assertThat(perChunkSql).containsIgnoringCase("region");
        assertThat(perChunkSql).containsIgnoringCase("name");
        assertThat(perChunkSql).containsIgnoringCase("COUNT");
        assertThat(perChunkSql).containsIgnoringCase("SUM");
        assertThat(perChunkSql).containsIgnoringCase("MIN");
        assertThat(perChunkSql).containsIgnoringCase("MAX");
        assertThat(perChunkSql).containsIgnoringCase("WHERE");
        assertThat(perChunkSql).containsIgnoringCase("GROUP BY");
        
        // Verify combine has all components
        String combineSql = result.combineSql();
        assertThat(combineSql).containsIgnoringCase("region");
        assertThat(combineSql).containsIgnoringCase("name");
        assertThat(combineSql).containsIgnoringCase("SUM");
        assertThat(combineSql).containsIgnoringCase("MIN");
        assertThat(combineSql).containsIgnoringCase("MAX");
        assertThat(combineSql).containsIgnoringCase("GROUP BY");
        assertThat(combineSql).containsIgnoringCase("ORDER BY");
        assertThat(combineSql).doesNotContainIgnoringCase("WHERE sales");
    }

    // ========== Simple Select with GROUP BY Tests ==========

    @Test
    void testSimpleSelectWithGroupBySingleColumn() throws Exception {
        // A simple select with a GROUP BY but no aggregations (acts like a DISTINCT)
        String sql = "SELECT region FROM data GROUP BY region";
        PlanningRequest request = new PlanningRequest(sql, schema);

        PlanningResult result = planner.plan(request);

        // Per-chunk should retain the exact select items and the GROUP BY
        assertThat(result.perChunkSql()).containsIgnoringCase("SELECT region");
        assertThat(result.perChunkSql()).containsIgnoringCase("FROM input_table");
        assertThat(result.perChunkSql()).containsIgnoringCase("GROUP BY region");

        // Combine should retain the exact select items and the GROUP BY (no SELECT * fallback)
        assertThat(result.combineSql()).containsIgnoringCase("SELECT region");
        assertThat(result.combineSql()).containsIgnoringCase("FROM partial_results");
        assertThat(result.combineSql()).containsIgnoringCase("GROUP BY region");
        assertThat(result.combineSql()).doesNotContainIgnoringCase("SELECT *");
    }

    @Test
    void testSimpleSelectWithGroupByMultipleColumns() throws Exception {
        String sql = "SELECT region, name FROM data GROUP BY region, name";
        PlanningRequest request = new PlanningRequest(sql, schema);

        PlanningResult result = planner.plan(request);

        // Per-chunk check
        assertThat(result.perChunkSql()).containsIgnoringCase("SELECT region, name");
        assertThat(result.perChunkSql()).containsIgnoringCase("GROUP BY region, name");

        // Combine check
        assertThat(result.combineSql()).containsIgnoringCase("SELECT region, name");
        assertThat(result.combineSql()).containsIgnoringCase("GROUP BY region, name");
    }

    @Test
    void testSimpleSelectWithGroupByAndWhere() throws Exception {
        String sql = "SELECT region FROM data WHERE sales > 500 GROUP BY region";
        PlanningRequest request = new PlanningRequest(sql, schema);

        PlanningResult result = planner.plan(request);

        // Per-chunk should apply WHERE before grouping
        assertThat(result.perChunkSql()).containsIgnoringCase("WHERE sales > 500");
        assertThat(result.perChunkSql()).containsIgnoringCase("GROUP BY region");

        // Combine should group but NOT include the WHERE clause
        assertThat(result.combineSql()).doesNotContainIgnoringCase("WHERE");
        assertThat(result.combineSql()).containsIgnoringCase("GROUP BY region");
    }

    @Test
    void testSimpleSelectWithGroupByAndOrderBy() throws Exception {
        String sql = "SELECT region FROM data GROUP BY region ORDER BY region DESC";
        PlanningRequest request = new PlanningRequest(sql, schema);

        PlanningResult result = planner.plan(request);

        // Per-chunk should group; with presorting enabled, also gets ORDER BY
        assertThat(result.perChunkSql()).containsIgnoringCase("GROUP BY region");
        assertThat(result.perChunkSql()).containsIgnoringCase("ORDER BY");

        // Combine should have both GROUP BY and ORDER BY
        assertThat(result.combineSql()).containsIgnoringCase("GROUP BY region");
        assertThat(result.combineSql()).containsIgnoringCase("ORDER BY region DESC");
    }

    @Test
    void workerPresorting_canBeEnabledExplicitly() throws Exception {
        QueryPlannerService presortingPlanner = new QueryPlannerService(
                new QueryValidatorService(),
                new AggregationRewriter(),
                true);

        PlanningResult result = presortingPlanner.plan(
                new PlanningRequest(
                        "SELECT * FROM data ORDER BY sales DESC",
                        schema));

        assertThat(result.perChunkSql())
                .containsIgnoringCase("ORDER BY sales DESC");
        assertThat(result.combineSql())
                .containsIgnoringCase("ORDER BY sales DESC");
    }

}
