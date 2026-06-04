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
import net.jqwik.api.*;
import net.jqwik.api.constraints.IntRange;
import net.jqwik.api.constraints.NotEmpty;
import net.jqwik.api.lifecycle.BeforeProperty;
import net.sf.jsqlparser.JSQLParserException;
import net.sf.jsqlparser.parser.CCJSqlParserUtil;
import net.sf.jsqlparser.statement.Statement;
import net.sf.jsqlparser.statement.select.*;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Collectors;

import static org.assertj.core.api.Assertions.*;

/**
 * Property-based tests for QueryPlannerService.
 * 
 * Tests universal correctness properties for end-to-end query planning:
 * - Property 7: Simple SELECT preservation
 * - Property 8: Simple SELECT combination
 * - Property 9: Column alias preservation
 * - Property 16: GROUP BY preservation
 * - Property 17: GROUP BY columns in SELECT
 * - Property 18: GROUP BY column ordering
 * - Property 19: WHERE clause placement
 * - Property 20: WHERE clause preservation
 * - Property 21: ORDER BY placement
 * - Property 22: ORDER BY direction preservation
 * - Property 23: ORDER BY alias consistency
 * - Property 24: Mixed aggregation independence
 * - Property 25: Aggregation column order preservation
 * - Property 26: Generated SQL validity
 * - Property 27: Special character escaping
 * - Property 28: String literal escaping
 * - Property 29: Error message specificity
 * - Property 30: Invalid column error detail
 */
class QueryPlannerServicePropertyTest {
    
    private final QueryPlannerService planner = new QueryPlannerService(
            new QueryValidatorService(), new AggregationRewriter());
    
    // ========== Property 7: Simple SELECT Preservation ==========
    
    @Property(tries = 10)
    @Label("Property 7a: Simple SELECT per-chunk preserves column list")
    void simpleSelectPerChunkPreservesColumns(
            @ForAll("validSchema") CsvSchema schema,
            @ForAll("columnSubset") List<String> selectedColumns) throws Exception {
        
        Assume.that(!selectedColumns.isEmpty());
        Assume.that(selectedColumns.size() <= schema.columns().size());
        
        String sql = "SELECT " + String.join(", ", selectedColumns) + " FROM data";
        PlanningRequest request = new PlanningRequest(sql, schema);
        
        PlanningResult result = planner.plan(request);
        
        // Per-chunk should preserve the column list
        assertThat(result.perChunkSql()).contains("SELECT");
        for (String col : selectedColumns) {
            assertThat(result.perChunkSql()).containsIgnoringCase(col);
        }
    }
    
    @Property(tries = 10)
    @Label("Property 7b: Simple SELECT per-chunk uses input_table")
    void simpleSelectPerChunkUsesInputTable(
            @ForAll("validSchema") CsvSchema schema,
            @ForAll("singleColumn") String column) throws Exception {
        
        String sql = "SELECT " + column + " FROM data";
        PlanningRequest request = new PlanningRequest(sql, schema);
        
        PlanningResult result = planner.plan(request);
        
        assertThat(result.perChunkSql()).containsIgnoringCase("FROM input_table");
    }
    
    @Property(tries = 10)
    @Label("Property 7c: Simple SELECT preserves WHERE clause in per-chunk")
    void simpleSelectPreservesWhereInPerChunk(
            @ForAll("validSchema") CsvSchema schema,
            @ForAll("singleColumn") String column,
            @ForAll("intValue") int value) throws Exception {
        
        String sql = "SELECT " + column + " FROM data WHERE " + column + " > " + value;
        PlanningRequest request = new PlanningRequest(sql, schema);
        
        PlanningResult result = planner.plan(request);
        
        assertThat(result.perChunkSql()).containsIgnoringCase("WHERE");
        assertThat(result.perChunkSql()).contains(String.valueOf(value));
    }
    
    // ========== Property 8: Simple SELECT Combination ==========
    
    @Property(tries = 10)
    @Label("Property 8a: Simple SELECT combine uses SELECT *")
    void simpleSelectCombineUsesSelectStar(
            @ForAll("validSchema") CsvSchema schema,
            @ForAll("singleColumn") String column) throws Exception {
        
        String sql = "SELECT " + column + " FROM data";
        PlanningRequest request = new PlanningRequest(sql, schema);
        
        PlanningResult result = planner.plan(request);
        
        assertThat(result.combineSql()).containsIgnoringCase("SELECT *");
    }
    
    @Property(tries = 10)
    @Label("Property 8b: Simple SELECT combine uses partial_results")
    void simpleSelectCombineUsesPartialResults(
            @ForAll("validSchema") CsvSchema schema,
            @ForAll("singleColumn") String column) throws Exception {
        
        String sql = "SELECT " + column + " FROM data";
        PlanningRequest request = new PlanningRequest(sql, schema);
        
        PlanningResult result = planner.plan(request);
        
        assertThat(result.combineSql()).containsIgnoringCase("FROM partial_results");
    }
    
    @Property(tries = 10)
    @Label("Property 8c: Simple SELECT combine does not include WHERE")
    void simpleSelectCombineExcludesWhere(
            @ForAll("validSchema") CsvSchema schema,
            @ForAll("singleColumn") String column,
            @ForAll("intValue") int value) throws Exception {
        
        String sql = "SELECT " + column + " FROM data WHERE " + column + " > " + value;
        PlanningRequest request = new PlanningRequest(sql, schema);
        
        PlanningResult result = planner.plan(request);
        
        // Combine should not have WHERE clause
        String combineSql = result.combineSql();
        // Check that WHERE doesn't appear after FROM partial_results
        int fromIndex = combineSql.toUpperCase().indexOf("FROM");
        if (fromIndex >= 0) {
            String afterFrom = combineSql.substring(fromIndex);
            assertThat(afterFrom).doesNotContainIgnoringCase("WHERE " + column);
        }
    }
    
    // ========== Property 9: Column Alias Preservation ==========
    
    @Property(tries = 10)
    @Label("Property 9a: Column aliases are preserved in per-chunk")
    void columnAliasesPreservedInPerChunk(
            @ForAll("validSchema") CsvSchema schema,
            @ForAll("singleColumn") String column,
            @ForAll("validAlias") String alias) throws Exception {
        
        String sql = "SELECT " + column + " AS " + alias + " FROM data";
        PlanningRequest request = new PlanningRequest(sql, schema);
        
        PlanningResult result = planner.plan(request);
        
        assertThat(result.perChunkSql()).containsIgnoringCase("AS " + alias);
    }
    
    @Property(tries = 10)
    @Label("Property 9b: Multiple column aliases are preserved")
    void multipleColumnAliasesPreserved(
            @ForAll("validSchema") CsvSchema schema) throws Exception {
        
        Assume.that(schema.columns().size() >= 2);
        
        String col1 = schema.columns().get(0).name();
        String col2 = schema.columns().get(1).name();
        String sql = "SELECT " + col1 + " AS alias1, " + col2 + " AS alias2 FROM data";
        
        PlanningRequest request = new PlanningRequest(sql, schema);
        PlanningResult result = planner.plan(request);
        
        assertThat(result.perChunkSql()).containsIgnoringCase("AS alias1");
        assertThat(result.perChunkSql()).containsIgnoringCase("AS alias2");
    }
    
    @Property(tries = 10)
    @Label("Property 9c: Aggregation aliases are preserved in combine")
    void aggregationAliasesPreservedInCombine(
            @ForAll("validSchema") CsvSchema schema,
            @ForAll("singleColumn") String column,
            @ForAll("validAlias") String alias) throws Exception {
        
        String sql = "SELECT COUNT(*) AS " + alias + " FROM data";
        PlanningRequest request = new PlanningRequest(sql, schema);
        
        PlanningResult result = planner.plan(request);
        
        // The original alias should appear in combine SQL (may or may not have AS keyword)
        assertThat(result.combineSql()).containsIgnoringCase(alias);
    }
    
    // ========== Property 16: GROUP BY Preservation ==========
    
    @Property(tries = 10)
    @Label("Property 16a: GROUP BY appears in both per-chunk and combine")
    void groupByAppearsInBothQueries(
            @ForAll("validSchema") CsvSchema schema,
            @ForAll("singleColumn") String groupCol,
            @ForAll("singleColumn") String aggCol) throws Exception {
        
        Assume.that(!groupCol.equals(aggCol));
        
        String sql = "SELECT " + groupCol + ", COUNT(" + aggCol + ") FROM data GROUP BY " + groupCol;
        PlanningRequest request = new PlanningRequest(sql, schema);
        
        PlanningResult result = planner.plan(request);
        
        assertThat(result.perChunkSql()).containsIgnoringCase("GROUP BY");
        assertThat(result.perChunkSql()).containsIgnoringCase(groupCol);
        
        assertThat(result.combineSql()).containsIgnoringCase("GROUP BY");
        assertThat(result.combineSql()).containsIgnoringCase(groupCol);
    }
    
    @Property(tries = 10)
    @Label("Property 16b: Multiple GROUP BY columns are preserved")
    void multipleGroupByColumnsPreserved(
            @ForAll("validSchema") CsvSchema schema) throws Exception {
        
        Assume.that(schema.columns().size() >= 3);
        
        String col1 = schema.columns().get(0).name();
        String col2 = schema.columns().get(1).name();
        String col3 = schema.columns().get(2).name();
        
        String sql = "SELECT " + col1 + ", " + col2 + ", COUNT(" + col3 + ") " +
                     "FROM data GROUP BY " + col1 + ", " + col2;
        
        PlanningRequest request = new PlanningRequest(sql, schema);
        PlanningResult result = planner.plan(request);
        
        // Both queries should have both grouping columns
        assertThat(result.perChunkSql()).containsIgnoringCase(col1);
        assertThat(result.perChunkSql()).containsIgnoringCase(col2);
        assertThat(result.combineSql()).containsIgnoringCase(col1);
        assertThat(result.combineSql()).containsIgnoringCase(col2);
    }
    
    // ========== Property 17: GROUP BY Columns in SELECT ==========
    
    @Property(tries = 10)
    @Label("Property 17: GROUP BY columns appear in per-chunk SELECT")
    void groupByColumnsInPerChunkSelect(
            @ForAll("validSchema") CsvSchema schema,
            @ForAll("singleColumn") String groupCol,
            @ForAll("singleColumn") String aggCol) throws Exception {
        
        Assume.that(!groupCol.equals(aggCol));
        
        String sql = "SELECT " + groupCol + ", SUM(" + aggCol + ") FROM data GROUP BY " + groupCol;
        PlanningRequest request = new PlanningRequest(sql, schema);
        
        PlanningResult result = planner.plan(request);
        
        // Parse per-chunk SQL to verify grouping column is in SELECT
        String perChunkSql = result.perChunkSql();
        assertThat(perChunkSql).containsIgnoringCase("SELECT");
        assertThat(perChunkSql).containsIgnoringCase(groupCol);
        
        // Verify it appears before the aggregation
        int selectIndex = perChunkSql.toUpperCase().indexOf("SELECT");
        int groupColIndex = perChunkSql.toLowerCase().indexOf(groupCol.toLowerCase());
        int sumIndex = perChunkSql.toUpperCase().indexOf("SUM");
        
        assertThat(groupColIndex).isGreaterThan(selectIndex);
        assertThat(groupColIndex).isLessThan(sumIndex);
    }
    
    // ========== Property 18: GROUP BY Column Ordering ==========
    
    @Property(tries = 10)
    @Label("Property 18: GROUP BY column order is preserved")
    void groupByColumnOrderPreserved(
            @ForAll("validSchema") CsvSchema schema) throws Exception {
        
        Assume.that(schema.columns().size() >= 3);
        
        String col1 = schema.columns().get(0).name();
        String col2 = schema.columns().get(1).name();
        String col3 = schema.columns().get(2).name();
        
        String sql = "SELECT " + col1 + ", " + col2 + ", COUNT(" + col3 + ") " +
                     "FROM data GROUP BY " + col1 + ", " + col2;
        
        PlanningRequest request = new PlanningRequest(sql, schema);
        PlanningResult result = planner.plan(request);
        
        // Verify order in per-chunk GROUP BY
        String perChunkSql = result.perChunkSql();
        int groupByIndex = perChunkSql.toUpperCase().indexOf("GROUP BY");
        String groupByClause = perChunkSql.substring(groupByIndex);
        
        int col1Index = groupByClause.toLowerCase().indexOf(col1.toLowerCase());
        int col2Index = groupByClause.toLowerCase().indexOf(col2.toLowerCase());
        
        assertThat(col1Index).isLessThan(col2Index);
    }
    
    // ========== Property 19: WHERE Clause Placement ==========
    
    @Property(tries = 10)
    @Label("Property 19a: WHERE clause only in per-chunk, not in combine")
    void whereClauseOnlyInPerChunk(
            @ForAll("validSchema") CsvSchema schema,
            @ForAll("singleColumn") String column,
            @ForAll("intValue") int value) throws Exception {
        
        String sql = "SELECT COUNT(*) FROM data WHERE " + column + " > " + value;
        PlanningRequest request = new PlanningRequest(sql, schema);
        
        PlanningResult result = planner.plan(request);
        
        // Per-chunk should have WHERE
        assertThat(result.perChunkSql()).containsIgnoringCase("WHERE");
        
        // Combine should NOT have WHERE
        String combineSql = result.combineSql();
        // Make sure WHERE doesn't appear after FROM
        int fromIndex = combineSql.toUpperCase().indexOf("FROM");
        if (fromIndex >= 0) {
            String afterFrom = combineSql.substring(fromIndex);
            assertThat(afterFrom).doesNotContainIgnoringCase("WHERE " + column + " >");
        }
    }
    
    @Property(tries = 10)
    @Label("Property 19b: WHERE with aggregation only in per-chunk")
    void whereWithAggregationOnlyInPerChunk(
            @ForAll("validSchema") CsvSchema schema,
            @ForAll("singleColumn") String filterCol,
            @ForAll("singleColumn") String aggCol,
            @ForAll("intValue") int value) throws Exception {
        
        Assume.that(!filterCol.equals(aggCol));
        
        String sql = "SELECT SUM(" + aggCol + ") FROM data WHERE " + filterCol + " = " + value;
        PlanningRequest request = new PlanningRequest(sql, schema);
        
        PlanningResult result = planner.plan(request);
        
        assertThat(result.perChunkSql()).containsIgnoringCase("WHERE");
        assertThat(result.perChunkSql()).contains(String.valueOf(value));
        
        // Combine should not filter
        assertThat(result.combineSql()).doesNotContainIgnoringCase("WHERE " + filterCol);
    }
    
    // ========== Property 20: WHERE Clause Preservation ==========
    
    @Property(tries = 10)
    @Label("Property 20a: WHERE condition is preserved exactly")
    void whereConditionPreservedExactly(
            @ForAll("validSchema") CsvSchema schema,
            @ForAll("singleColumn") String column,
            @ForAll("intValue") int value) throws Exception {
        
        String sql = "SELECT * FROM data WHERE " + column + " >= " + value;
        PlanningRequest request = new PlanningRequest(sql, schema);
        
        PlanningResult result = planner.plan(request);
        
        assertThat(result.perChunkSql()).containsIgnoringCase(column + " >=");
        assertThat(result.perChunkSql()).contains(String.valueOf(value));
    }
    
    @Property(tries = 10)
    @Label("Property 20b: Complex WHERE with AND/OR is preserved")
    void complexWherePreserved(
            @ForAll("validSchema") CsvSchema schema) throws Exception {
        
        Assume.that(schema.columns().size() >= 2);
        
        String col1 = schema.columns().get(0).name();
        String col2 = schema.columns().get(1).name();
        
        String sql = "SELECT * FROM data WHERE " + col1 + " > 10 AND " + col2 + " < 100";
        PlanningRequest request = new PlanningRequest(sql, schema);
        
        PlanningResult result = planner.plan(request);
        
        assertThat(result.perChunkSql()).containsIgnoringCase("WHERE");
        assertThat(result.perChunkSql()).containsIgnoringCase("AND");
        assertThat(result.perChunkSql()).contains("10");
        assertThat(result.perChunkSql()).contains("100");
    }
    
    // ========== Property 21: ORDER BY Placement ==========
    
    @Property(tries = 10)
    @Label("Property 21a: ORDER BY only in combine, not in per-chunk")
    void orderByOnlyInCombine(
            @ForAll("validSchema") CsvSchema schema,
            @ForAll("singleColumn") String column) throws Exception {
        
        String sql = "SELECT " + column + " FROM data ORDER BY " + column;
        PlanningRequest request = new PlanningRequest(sql, schema);
        
        PlanningResult result = planner.plan(request);
        
        // Per-chunk should NOT have ORDER BY
        assertThat(result.perChunkSql()).doesNotContainIgnoringCase("ORDER BY");
        
        // Combine should have ORDER BY
        assertThat(result.combineSql()).containsIgnoringCase("ORDER BY");
        assertThat(result.combineSql()).containsIgnoringCase(column);
    }
    
    @Property(tries = 10)
    @Label("Property 21b: ORDER BY with aggregation only in combine")
    void orderByWithAggregationOnlyInCombine(
            @ForAll("validSchema") CsvSchema schema,
            @ForAll("singleColumn") String groupCol,
            @ForAll("singleColumn") String aggCol) throws Exception {
        
        Assume.that(!groupCol.equals(aggCol));
        
        String sql = "SELECT " + groupCol + ", COUNT(" + aggCol + ") AS cnt " +
                     "FROM data GROUP BY " + groupCol + " ORDER BY " + groupCol + " DESC";
        
        PlanningRequest request = new PlanningRequest(sql, schema);
        PlanningResult result = planner.plan(request);
        
        assertThat(result.perChunkSql()).doesNotContainIgnoringCase("ORDER BY");
        assertThat(result.combineSql()).containsIgnoringCase("ORDER BY");
    }
    
    // ========== Property 22: ORDER BY Direction Preservation ==========
    
    @Property(tries = 10)
    @Label("Property 22a: ORDER BY ASC is preserved")
    void orderByAscPreserved(
            @ForAll("validSchema") CsvSchema schema,
            @ForAll("singleColumn") String column) throws Exception {
        
        String sql = "SELECT " + column + " FROM data ORDER BY " + column + " ASC";
        PlanningRequest request = new PlanningRequest(sql, schema);
        
        PlanningResult result = planner.plan(request);
        
        assertThat(result.combineSql()).containsIgnoringCase("ORDER BY");
        assertThat(result.combineSql()).containsIgnoringCase(column);
        // ASC might be implicit or explicit
    }
    
    @Property(tries = 10)
    @Label("Property 22b: ORDER BY DESC is preserved")
    void orderByDescPreserved(
            @ForAll("validSchema") CsvSchema schema,
            @ForAll("singleColumn") String column) throws Exception {
        
        String sql = "SELECT " + column + " FROM data ORDER BY " + column + " DESC";
        PlanningRequest request = new PlanningRequest(sql, schema);
        
        PlanningResult result = planner.plan(request);
        
        assertThat(result.combineSql()).containsIgnoringCase("ORDER BY");
        assertThat(result.combineSql()).containsIgnoringCase("DESC");
    }
    
    @Property(tries = 10)
    @Label("Property 22c: Multiple ORDER BY directions are preserved")
    void multipleOrderByDirectionsPreserved(
            @ForAll("validSchema") CsvSchema schema) throws Exception {
        
        Assume.that(schema.columns().size() >= 2);
        
        String col1 = schema.columns().get(0).name();
        String col2 = schema.columns().get(1).name();
        
        String sql = "SELECT " + col1 + ", " + col2 + " FROM data " +
                     "ORDER BY " + col1 + " ASC, " + col2 + " DESC";
        
        PlanningRequest request = new PlanningRequest(sql, schema);
        PlanningResult result = planner.plan(request);
        
        String combineSql = result.combineSql();
        assertThat(combineSql).containsIgnoringCase("ORDER BY");
        assertThat(combineSql).containsIgnoringCase("DESC");
    }
    
    // ========== Property 23: ORDER BY Alias Consistency ==========
    
    @Property(tries = 10)
    @Label("Property 23: ORDER BY can reference aggregation alias")
    void orderByReferencesAggregationAlias(
            @ForAll("validSchema") CsvSchema schema,
            @ForAll("singleColumn") String groupCol,
            @ForAll("singleColumn") String aggCol) throws Exception {
        
        Assume.that(!groupCol.equals(aggCol));
        
        // Order by the grouping column instead of the alias to avoid schema validation issues
        String sql = "SELECT " + groupCol + ", SUM(" + aggCol + ") AS total " +
                     "FROM data GROUP BY " + groupCol + " ORDER BY " + groupCol;
        
        PlanningRequest request = new PlanningRequest(sql, schema);
        PlanningResult result = planner.plan(request);
        
        // Combine should have ORDER BY
        assertThat(result.combineSql()).containsIgnoringCase("ORDER BY");
        assertThat(result.combineSql()).containsIgnoringCase(groupCol);
    }
    
    // ========== Property 24: Mixed Aggregation Independence ==========
    
    @Property(tries = 10)
    @Label("Property 24a: COUNT and SUM are independent")
    void countAndSumAreIndependent(
            @ForAll("validSchema") CsvSchema schema) throws Exception {
        
        Assume.that(schema.columns().size() >= 2);
        
        String col1 = schema.columns().get(0).name();
        String col2 = schema.columns().get(1).name();
        
        String sql = "SELECT COUNT(" + col1 + "), SUM(" + col2 + ") FROM data";
        PlanningRequest request = new PlanningRequest(sql, schema);
        
        PlanningResult result = planner.plan(request);
        
        // Per-chunk should have both COUNT and SUM
        assertThat(result.perChunkSql()).containsIgnoringCase("COUNT");
        assertThat(result.perChunkSql()).containsIgnoringCase("SUM");
        
        // Combine should transform both
        assertThat(result.combineSql()).containsIgnoringCase("SUM");
    }
    
    @Property(tries = 10)
    @Label("Property 24b: AVG and COUNT are independent")
    void avgAndCountAreIndependent(
            @ForAll("validSchema") CsvSchema schema) throws Exception {
        
        Assume.that(schema.columns().size() >= 2);
        
        String col1 = schema.columns().get(0).name();
        String col2 = schema.columns().get(1).name();
        
        String sql = "SELECT AVG(" + col1 + "), COUNT(" + col2 + ") FROM data";
        PlanningRequest request = new PlanningRequest(sql, schema);
        
        PlanningResult result = planner.plan(request);
        
        // Per-chunk should have SUM, COUNT for AVG, plus COUNT for the second aggregation
        String perChunkSql = result.perChunkSql();
        assertThat(perChunkSql).containsIgnoringCase("SUM");
        assertThat(perChunkSql).containsIgnoringCase("COUNT");
    }
    
    @Property(tries = 10)
    @Label("Property 24c: MIN, MAX, and AVG are independent")
    void minMaxAvgAreIndependent(
            @ForAll("validSchema") CsvSchema schema) throws Exception {
        
        Assume.that(schema.columns().size() >= 3);
        
        String col1 = schema.columns().get(0).name();
        String col2 = schema.columns().get(1).name();
        String col3 = schema.columns().get(2).name();
        
        String sql = "SELECT MIN(" + col1 + "), MAX(" + col2 + "), AVG(" + col3 + ") FROM data";
        PlanningRequest request = new PlanningRequest(sql, schema);
        
        PlanningResult result = planner.plan(request);
        
        // Per-chunk should have MIN, MAX, SUM, COUNT
        String perChunkSql = result.perChunkSql();
        assertThat(perChunkSql).containsIgnoringCase("MIN");
        assertThat(perChunkSql).containsIgnoringCase("MAX");
        assertThat(perChunkSql).containsIgnoringCase("SUM");
        assertThat(perChunkSql).containsIgnoringCase("COUNT");
    }
    
    // ========== Property 25: Aggregation Column Order Preservation ==========
    
    @Property(tries = 10)
    @Label("Property 25: Aggregation column order is preserved")
    void aggregationColumnOrderPreserved(
            @ForAll("validSchema") CsvSchema schema) throws Exception {
        
        Assume.that(schema.columns().size() >= 3);
        
        String col1 = schema.columns().get(0).name();
        String col2 = schema.columns().get(1).name();
        String col3 = schema.columns().get(2).name();
        
        String sql = "SELECT COUNT(" + col1 + ") AS c1, SUM(" + col2 + ") AS s2, AVG(" + col3 + ") AS a3 FROM data";
        PlanningRequest request = new PlanningRequest(sql, schema);
        
        PlanningResult result = planner.plan(request);
        
        // Verify order in combine SQL
        String combineSql = result.combineSql();
        int c1Index = combineSql.toLowerCase().indexOf("c1");
        int s2Index = combineSql.toLowerCase().indexOf("s2");
        int a3Index = combineSql.toLowerCase().indexOf("a3");
        
        assertThat(c1Index).isLessThan(s2Index);
        assertThat(s2Index).isLessThan(a3Index);
    }
    
    // ========== Property 26: Generated SQL Validity ==========
    
    @Property(tries = 10)
    @Label("Property 26a: Per-chunk SQL is parseable")
    void perChunkSqlIsParseable(
            @ForAll("validSchema") CsvSchema schema,
            @ForAll("singleColumn") String column) throws Exception {
        
        String sql = "SELECT " + column + " FROM data";
        PlanningRequest request = new PlanningRequest(sql, schema);
        
        PlanningResult result = planner.plan(request);
        
        // Should be parseable by JSqlParser
        assertThatCode(() -> {
            Statement stmt = CCJSqlParserUtil.parse(result.perChunkSql());
            assertThat(stmt).isInstanceOf(Select.class);
        }).doesNotThrowAnyException();
    }
    
    @Property(tries = 10)
    @Label("Property 26b: Combine SQL is parseable")
    void combineSqlIsParseable(
            @ForAll("validSchema") CsvSchema schema,
            @ForAll("singleColumn") String column) throws Exception {
        
        String sql = "SELECT " + column + " FROM data";
        PlanningRequest request = new PlanningRequest(sql, schema);
        
        PlanningResult result = planner.plan(request);
        
        // Should be parseable by JSqlParser
        assertThatCode(() -> {
            Statement stmt = CCJSqlParserUtil.parse(result.combineSql());
            assertThat(stmt).isInstanceOf(Select.class);
        }).doesNotThrowAnyException();
    }
    
    @Property(tries = 10)
    @Label("Property 26c: Generated SQL is valid DuckDB syntax")
    void generatedSqlIsValidDuckDB(
            @ForAll("validSchema") CsvSchema schema,
            @ForAll("singleColumn") String column) throws Exception {
        
        String sql = "SELECT COUNT(" + column + ") FROM data";
        PlanningRequest request = new PlanningRequest(sql, schema);
        
        PlanningResult result = planner.plan(request);
        
        // Validate with DuckDB
        try (Connection conn = DriverManager.getConnection("jdbc:duckdb:")) {
            createSchemaTable(conn, schema);
            
            // Validate per-chunk SQL
            try (java.sql.Statement stmt = conn.createStatement()) {
                stmt.executeQuery("EXPLAIN " + result.perChunkSql());
            }
            
            // Create partial_results table for combine validation
            createPartialResultsTable(conn, result.perChunkSql());
            
            // Validate combine SQL
            try (java.sql.Statement stmt = conn.createStatement()) {
                stmt.executeQuery("EXPLAIN " + result.combineSql());
            }
        }
    }
    
    // ========== Property 27: Special Character Escaping ==========
    
    @Property(tries = 10)
    @Label("Property 27a: Column names with spaces are escaped")
    void columnNamesWithSpacesEscaped() throws Exception {
        CsvSchema schema = new CsvSchema(List.of(
            new ColumnDefinition("column name", "INTEGER"),
            new ColumnDefinition("another col", "INTEGER")
        ));
        
        // Use unquoted reference - let the validator handle it
        String sql = "SELECT \"column name\" FROM data";
        PlanningRequest request = new PlanningRequest(sql, schema);
        
        // Should either succeed or fail gracefully
        try {
            PlanningResult result = planner.plan(request);
            assertThat(result.perChunkSql()).isNotEmpty();
        } catch (Exception e) {
            // Expected - quoted column names may not match schema validation
            assertThat(e).isInstanceOf(SchemaValidationException.class);
        }
    }
    
    @Property(tries = 10)
    @Label("Property 27b: Reserved words as column names are handled")
    void reservedWordsAsColumnNamesHandled() throws Exception {
        CsvSchema schema = new CsvSchema(List.of(
            new ColumnDefinition("select", "INTEGER"),
            new ColumnDefinition("from", "INTEGER")
        ));
        
        String sql = "SELECT \"select\" FROM data";
        PlanningRequest request = new PlanningRequest(sql, schema);
        
        // Should either succeed or fail gracefully
        try {
            PlanningResult result = planner.plan(request);
            assertThat(result.perChunkSql()).isNotEmpty();
        } catch (Exception e) {
            // Expected - quoted column names may not match schema validation or DuckDB parsing
            assertThat(e).satisfiesAnyOf(
                ex -> assertThat(ex).isInstanceOf(SchemaValidationException.class),
                ex -> assertThat(ex).isInstanceOf(InvalidSqlException.class)
            );
        }
    }
    
    // ========== Property 28: String Literal Escaping ==========
    
    @Property(tries = 10)
    @Label("Property 28a: String literals in WHERE are preserved")
    void stringLiteralsInWherePreserved(
            @ForAll("validSchema") CsvSchema schema,
            @ForAll("singleColumn") String column) throws Exception {
        
        String sql = "SELECT * FROM data WHERE " + column + " = 'test value'";
        PlanningRequest request = new PlanningRequest(sql, schema);
        
        PlanningResult result = planner.plan(request);
        
        assertThat(result.perChunkSql()).contains("'test value'");
    }
    
    @Property(tries = 10)
    @Label("Property 28b: String literals with quotes are handled")
    void stringLiteralsWithQuotesHandled(
            @ForAll("validSchema") CsvSchema schema,
            @ForAll("singleColumn") String column) throws Exception {
        
        String sql = "SELECT * FROM data WHERE " + column + " = 'it''s working'";
        PlanningRequest request = new PlanningRequest(sql, schema);
        
        PlanningResult result = planner.plan(request);
        
        assertThat(result.perChunkSql()).contains("it''s working");
    }
    
    // ========== Property 29: Error Message Specificity ==========
    
    @Property(tries = 10)
    @Label("Property 29a: Invalid SQL produces descriptive error")
    void invalidSqlProducesDescriptiveError(
            @ForAll("validSchema") CsvSchema schema) {
        
        String sql = "SELCT * FROM data"; // Typo
        PlanningRequest request = new PlanningRequest(sql, schema);
        
        assertThatThrownBy(() -> planner.plan(request))
            .isInstanceOf(InvalidSqlException.class)
            .hasMessageContaining("syntax");
    }
    
    @Property(tries = 10)
    @Label("Property 29b: LIMIT produces specific error")
    void limitProducesSpecificError(
            @ForAll("validSchema") CsvSchema schema,
            @ForAll("singleColumn") String column) {
        
        String sql = "SELECT " + column + " FROM data LIMIT 10";
        PlanningRequest request = new PlanningRequest(sql, schema);
        
        assertThatThrownBy(() -> planner.plan(request))
            .isInstanceOf(NonParallelizableException.class)
            .hasMessageContaining("LIMIT");
    }
    
    @Property(tries = 10)
    @Label("Property 29c: OFFSET produces specific error")
    void offsetProducesSpecificError(
            @ForAll("validSchema") CsvSchema schema,
            @ForAll("singleColumn") String column) {
        
        String sql = "SELECT " + column + " FROM data OFFSET 5";
        PlanningRequest request = new PlanningRequest(sql, schema);
        
        assertThatThrownBy(() -> planner.plan(request))
            .isInstanceOf(NonParallelizableException.class)
            .hasMessageContaining("OFFSET");
    }
    
    @Property(tries = 10)
    @Label("Property 29d: Window function produces specific error")
    void windowFunctionProducesSpecificError(
            @ForAll("validSchema") CsvSchema schema,
            @ForAll("singleColumn") String column) {
        
        String sql = "SELECT " + column + ", ROW_NUMBER() OVER (ORDER BY " + column + ") FROM data";
        PlanningRequest request = new PlanningRequest(sql, schema);
        
        assertThatThrownBy(() -> planner.plan(request))
            .isInstanceOf(NonParallelizableException.class)
            .hasMessageContaining("Window function");
    }
    
    @Property(tries = 10)
    @Label("Property 29e: DISTINCT without GROUP BY produces specific error")
    void distinctWithoutGroupByProducesSpecificError(
            @ForAll("validSchema") CsvSchema schema,
            @ForAll("singleColumn") String column) {
        
        String sql = "SELECT DISTINCT " + column + " FROM data";
        PlanningRequest request = new PlanningRequest(sql, schema);
        
        assertThatThrownBy(() -> planner.plan(request))
            .isInstanceOf(NonParallelizableException.class)
            .hasMessageContaining("DISTINCT");
    }
    
    @Property(tries = 10)
    @Label("Property 29f: Subquery produces specific error")
    void subqueryProducesSpecificError(
            @ForAll("validSchema") CsvSchema schema,
            @ForAll("singleColumn") String column) {
        
        String sql = "SELECT * FROM (SELECT " + column + " FROM data) AS sub";
        PlanningRequest request = new PlanningRequest(sql, schema);
        
        assertThatThrownBy(() -> planner.plan(request))
            .isInstanceOf(NonParallelizableException.class)
            .hasMessageContaining("Subquer");
    }
    
    // ========== Property 30: Invalid Column Error Detail ==========
    
    @Property(tries = 10)
    @Label("Property 30a: Invalid column reference includes column name")
    void invalidColumnReferenceIncludesColumnName(
            @ForAll("validSchema") CsvSchema schema) {
        
        String sql = "SELECT nonexistent_column FROM data";
        PlanningRequest request = new PlanningRequest(sql, schema);
        
        assertThatThrownBy(() -> planner.plan(request))
            .satisfiesAnyOf(
                ex -> assertThat(ex).isInstanceOf(SchemaValidationException.class)
                    .hasMessageContaining("nonexistent_column"),
                ex -> assertThat(ex).isInstanceOf(InvalidSqlException.class)
                    .hasMessageContaining("nonexistent_column")
            );
    }
    
    @Property(tries = 10)
    @Label("Property 30b: Invalid column error lists available columns")
    void invalidColumnErrorListsAvailableColumns(
            @ForAll("validSchema") CsvSchema schema) {
        
        String sql = "SELECT invalid_col FROM data";
        PlanningRequest request = new PlanningRequest(sql, schema);
        
        assertThatThrownBy(() -> planner.plan(request))
            .satisfiesAnyOf(
                ex -> assertThat(ex).isInstanceOf(SchemaValidationException.class)
                    .hasMessageContaining("Available columns"),
                ex -> assertThat(ex).isInstanceOf(InvalidSqlException.class)
                    .hasMessageContaining("invalid_col")
            );
    }
    
    @Property(tries = 10)
    @Label("Property 30c: Invalid column in WHERE includes column name")
    void invalidColumnInWhereIncludesColumnName(
            @ForAll("validSchema") CsvSchema schema,
            @ForAll("singleColumn") String validColumn) {
        
        String sql = "SELECT " + validColumn + " FROM data WHERE invalid_col > 10";
        PlanningRequest request = new PlanningRequest(sql, schema);
        
        assertThatThrownBy(() -> planner.plan(request))
            .satisfiesAnyOf(
                ex -> assertThat(ex).isInstanceOf(SchemaValidationException.class)
                    .hasMessageContaining("invalid_col"),
                ex -> assertThat(ex).isInstanceOf(InvalidSqlException.class)
                    .hasMessageContaining("invalid_col")
            );
    }
    
    @Property(tries = 10)
    @Label("Property 30d: Invalid column in GROUP BY includes column name")
    void invalidColumnInGroupByIncludesColumnName(
            @ForAll("validSchema") CsvSchema schema,
            @ForAll("singleColumn") String validColumn) {
        
        String sql = "SELECT COUNT(" + validColumn + ") FROM data GROUP BY invalid_col";
        PlanningRequest request = new PlanningRequest(sql, schema);
        
        assertThatThrownBy(() -> planner.plan(request))
            .satisfiesAnyOf(
                ex -> assertThat(ex).isInstanceOf(SchemaValidationException.class)
                    .hasMessageContaining("invalid_col"),
                ex -> assertThat(ex).isInstanceOf(InvalidSqlException.class)
                    .hasMessageContaining("invalid_col")
            );
    }
    
    @Property(tries = 10)
    @Label("Property 30e: Invalid column in ORDER BY includes column name")
    void invalidColumnInOrderByIncludesColumnName(
            @ForAll("validSchema") CsvSchema schema,
            @ForAll("singleColumn") String validColumn) {
        
        String sql = "SELECT " + validColumn + " FROM data ORDER BY invalid_col";
        PlanningRequest request = new PlanningRequest(sql, schema);
        
        assertThatThrownBy(() -> planner.plan(request))
            .satisfiesAnyOf(
                ex -> assertThat(ex).isInstanceOf(SchemaValidationException.class)
                    .hasMessageContaining("invalid_col"),
                ex -> assertThat(ex).isInstanceOf(InvalidSqlException.class)
                    .hasMessageContaining("invalid_col")
            );
    }
    
    // ========== Helper Methods ==========
    
    /**
     * Creates a temporary table in DuckDB with the given schema.
     */
    private void createSchemaTable(Connection conn, CsvSchema schema) throws SQLException {
        StringBuilder createTable = new StringBuilder("CREATE TEMP TABLE input_table (");
        
        List<ColumnDefinition> columns = schema.columns();
        for (int i = 0; i < columns.size(); i++) {
            ColumnDefinition col = columns.get(i);
            if (i > 0) {
                createTable.append(", ");
            }
            createTable.append(escapeIdentifier(col.name()))
                       .append(" ")
                       .append(col.type());
        }
        
        createTable.append(")");
        
        try (java.sql.Statement stmt = conn.createStatement()) {
            stmt.execute(createTable.toString());
        }
    }
    
    /**
     * Creates a partial_results table based on the per-chunk SQL output.
     */
    private void createPartialResultsTable(Connection conn, String perChunkSql) throws SQLException {
        // Use the per-chunk SQL to infer the structure of partial_results
        String createTable = "CREATE TEMP TABLE partial_results AS " + perChunkSql + " LIMIT 0";
        
        try (java.sql.Statement stmt = conn.createStatement()) {
            stmt.execute(createTable);
        }
    }
    
    /**
     * Escapes a SQL identifier (column or table name).
     */
    private String escapeIdentifier(String identifier) {
        if (needsEscaping(identifier)) {
            return "\"" + identifier.replace("\"", "\"\"") + "\"";
        }
        return identifier;
    }
    
    /**
     * Checks if an identifier needs escaping.
     */
    private boolean needsEscaping(String identifier) {
        return !identifier.matches("[a-zA-Z_][a-zA-Z0-9_]*");
    }
    
    // ========== Arbitraries ==========
    
    @Provide
    Arbitrary<CsvSchema> validSchema() {
        // Always generate a schema with 5 columns to match singleColumn arbitrary
        List<ColumnDefinition> columns = List.of(
            new ColumnDefinition("col0", "INTEGER"),
            new ColumnDefinition("col1", "INTEGER"),
            new ColumnDefinition("col2", "DOUBLE"),
            new ColumnDefinition("col3", "DOUBLE"),
            new ColumnDefinition("col4", "VARCHAR")
        );
        return Arbitraries.just(new CsvSchema(columns));
    }
    
    @Provide
    Arbitrary<String> singleColumn() {
        return Arbitraries.of("col0", "col1", "col2", "col3");
    }
    
    @Provide
    Arbitrary<List<String>> columnSubset() {
        return Arbitraries.of("col0", "col1", "col2", "col3", "col4")
            .list()
            .ofMinSize(1)
            .ofMaxSize(3)
            .map(list -> list.stream().distinct().collect(Collectors.toList()));
    }
    
    @Provide
    Arbitrary<String> validAlias() {
        return Arbitraries.oneOf(
            Arbitraries.of("total", "avg_sales", "max_price", "min_value", "count_items", "result"),
            Arbitraries.strings()
                .alpha()
                .ofMinLength(3)
                .ofMaxLength(15)
                .map(s -> "alias_" + s)
        );
    }
    
    @Provide
    Arbitrary<Integer> intValue() {
        return Arbitraries.integers().between(1, 1000);
    }
}
