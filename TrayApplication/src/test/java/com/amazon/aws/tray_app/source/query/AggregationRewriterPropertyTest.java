package com.amazon.aws.tray_app.source.query;

import net.jqwik.api.*;
import net.jqwik.api.constraints.IntRange;
import net.jqwik.api.constraints.NotEmpty;
import net.sf.jsqlparser.expression.Alias;
import net.sf.jsqlparser.expression.Function;
import net.sf.jsqlparser.expression.operators.arithmetic.Division;
import net.sf.jsqlparser.expression.operators.relational.ExpressionList;
import net.sf.jsqlparser.schema.Column;
import net.sf.jsqlparser.statement.select.SelectItem;

import java.util.List;

import static org.assertj.core.api.Assertions.*;

/**
 * Property-based tests for AggregationRewriter.
 * 
 * Tests universal correctness properties:
 * - Property 10: COUNT with GROUP BY transformation
 * - Property 11: SUM with GROUP BY transformation
 * - Property 12: Multiple SUM independence
 * - Property 13: AVG with GROUP BY transformation
 * - Property 14: Multiple AVG independence
 * - Property 15: MIN/MAX with GROUP BY transformation
 */
class AggregationRewriterPropertyTest {
    
    private final AggregationRewriter rewriter = new AggregationRewriter();
    
    // ========== Property 10: COUNT with GROUP BY Transformation ==========
    
    @Property
    @Label("Property 10a: COUNT(*) per-chunk transformation preserves COUNT")
    void countStarPerChunkPreservesCount(@ForAll("validAlias") String alias) {
        Function countFunc = createCountStarFunction();
        
        List<SelectItem<?>> result = rewriter.rewriteForPerChunk(countFunc, alias);
        
        assertThat(result).hasSize(1);
        SelectItem<?> item = result.get(0);
        assertThat(item.getExpression()).isInstanceOf(Function.class);
        
        Function func = (Function) item.getExpression();
        assertThat(func.getName()).isEqualToIgnoringCase("COUNT");
        assertThat(item.getAlias().getName()).isEqualTo(alias);
    }
    
    @Property
    @Label("Property 10b: COUNT(column) per-chunk transformation preserves COUNT")
    void countColumnPerChunkPreservesCount(
            @ForAll("validColumnName") String columnName,
            @ForAll("validAlias") String alias) {
        
        Function countFunc = createCountColumnFunction(columnName);
        
        List<SelectItem<?>> result = rewriter.rewriteForPerChunk(countFunc, alias);
        
        assertThat(result).hasSize(1);
        SelectItem<?> item = result.get(0);
        assertThat(item.getExpression()).isInstanceOf(Function.class);
        
        Function func = (Function) item.getExpression();
        assertThat(func.getName()).isEqualToIgnoringCase("COUNT");
        assertThat(item.getAlias().getName()).isEqualTo(alias);
    }
    
    @Property
    @Label("Property 10c: COUNT combine transformation converts to SUM")
    void countCombineConvertsToSum(@ForAll("validAlias") String alias) {
        Function countFunc = createCountStarFunction();
        
        SelectItem<?> result = rewriter.rewriteForCombine(countFunc, alias);
        
        assertThat(result.getExpression()).isInstanceOf(Function.class);
        Function func = (Function) result.getExpression();
        assertThat(func.getName()).isEqualToIgnoringCase("SUM");
        assertThat(result.getAlias().getName()).isEqualTo(alias);
        
        // Verify it references the alias from per-chunk
        assertThat(func.getParameters()).isNotNull();
        assertThat(func.getParameters().get(0)).isInstanceOf(Column.class);
        Column col = (Column) func.getParameters().get(0);
        assertThat(col.getColumnName()).isEqualTo(alias);
    }
    
    @Property
    @Label("Property 10d: COUNT transformation preserves original alias in combine")
    void countTransformationPreservesOriginalAlias(@ForAll("validAlias") String originalAlias) {
        Function countFunc = createCountStarFunction();
        
        // Per-chunk uses original alias
        List<SelectItem<?>> perChunkResult = rewriter.rewriteForPerChunk(countFunc, originalAlias);
        assertThat(perChunkResult.get(0).getAlias().getName()).isEqualTo(originalAlias);
        
        // Combine also uses original alias
        SelectItem<?> combineResult = rewriter.rewriteForCombine(countFunc, originalAlias);
        assertThat(combineResult.getAlias().getName()).isEqualTo(originalAlias);
    }
    
    // ========== Property 11: SUM with GROUP BY Transformation ==========
    
    @Property
    @Label("Property 11a: SUM per-chunk transformation preserves SUM")
    void sumPerChunkPreservesSum(
            @ForAll("validColumnName") String columnName,
            @ForAll("validAlias") String alias) {
        
        Function sumFunc = createSumFunction(columnName);
        
        List<SelectItem<?>> result = rewriter.rewriteForPerChunk(sumFunc, alias);
        
        assertThat(result).hasSize(1);
        SelectItem<?> item = result.get(0);
        assertThat(item.getExpression()).isInstanceOf(Function.class);
        
        Function func = (Function) item.getExpression();
        assertThat(func.getName()).isEqualToIgnoringCase("SUM");
        assertThat(item.getAlias().getName()).isEqualTo(alias);
    }
    
    @Property
    @Label("Property 11b: SUM combine transformation converts to SUM of partial sums")
    void sumCombineConvertsToSumOfSums(@ForAll("validAlias") String alias) {
        Function sumFunc = createSumFunction("sales");
        
        SelectItem<?> result = rewriter.rewriteForCombine(sumFunc, alias);
        
        assertThat(result.getExpression()).isInstanceOf(Function.class);
        Function func = (Function) result.getExpression();
        assertThat(func.getName()).isEqualToIgnoringCase("SUM");
        assertThat(result.getAlias().getName()).isEqualTo(alias);
        
        // Verify it references the alias from per-chunk
        assertThat(func.getParameters()).isNotNull();
        assertThat(func.getParameters().get(0)).isInstanceOf(Column.class);
        Column col = (Column) func.getParameters().get(0);
        assertThat(col.getColumnName()).isEqualTo(alias);
    }
    
    @Property
    @Label("Property 11c: SUM transformation preserves column reference")
    void sumTransformationPreservesColumnReference(
            @ForAll("validColumnName") String columnName,
            @ForAll("validAlias") String alias) {
        
        Function sumFunc = createSumFunction(columnName);
        
        List<SelectItem<?>> result = rewriter.rewriteForPerChunk(sumFunc, alias);
        
        Function func = (Function) result.get(0).getExpression();
        assertThat(func.getParameters()).isNotNull();
        assertThat(func.getParameters().get(0)).isInstanceOf(Column.class);
        Column col = (Column) func.getParameters().get(0);
        assertThat(col.getColumnName()).isEqualTo(columnName);
    }
    
    // ========== Property 12: Multiple SUM Independence ==========
    
    @Property
    @Label("Property 12a: Multiple SUMs are transformed independently in per-chunk")
    void multipleSumsAreIndependentInPerChunk(
            @ForAll("validColumnName") String col1,
            @ForAll("validColumnName") String col2,
            @ForAll("validAlias") String alias1,
            @ForAll("validAlias") String alias2) {
        
        Assume.that(!col1.equals(col2));
        Assume.that(!alias1.equals(alias2));
        
        Function sum1 = createSumFunction(col1);
        Function sum2 = createSumFunction(col2);
        
        List<SelectItem<?>> result1 = rewriter.rewriteForPerChunk(sum1, alias1);
        List<SelectItem<?>> result2 = rewriter.rewriteForPerChunk(sum2, alias2);
        
        // Each SUM produces exactly one item
        assertThat(result1).hasSize(1);
        assertThat(result2).hasSize(1);
        
        // Aliases are different
        assertThat(result1.get(0).getAlias().getName()).isEqualTo(alias1);
        assertThat(result2.get(0).getAlias().getName()).isEqualTo(alias2);
        
        // Column references are different
        Function func1 = (Function) result1.get(0).getExpression();
        Function func2 = (Function) result2.get(0).getExpression();
        Column column1 = (Column) func1.getParameters().get(0);
        Column column2 = (Column) func2.getParameters().get(0);
        assertThat(column1.getColumnName()).isEqualTo(col1);
        assertThat(column2.getColumnName()).isEqualTo(col2);
    }
    
    @Property
    @Label("Property 12b: Multiple SUMs are transformed independently in combine")
    void multipleSumsAreIndependentInCombine(
            @ForAll("validAlias") String alias1,
            @ForAll("validAlias") String alias2) {
        
        Assume.that(!alias1.equals(alias2));
        
        Function sum1 = createSumFunction("col1");
        Function sum2 = createSumFunction("col2");
        
        SelectItem<?> result1 = rewriter.rewriteForCombine(sum1, alias1);
        SelectItem<?> result2 = rewriter.rewriteForCombine(sum2, alias2);
        
        // Each produces a SUM with its own alias
        assertThat(result1.getAlias().getName()).isEqualTo(alias1);
        assertThat(result2.getAlias().getName()).isEqualTo(alias2);
        
        // Each references its own per-chunk alias
        Function func1 = (Function) result1.getExpression();
        Function func2 = (Function) result2.getExpression();
        Column col1 = (Column) func1.getParameters().get(0);
        Column col2 = (Column) func2.getParameters().get(0);
        assertThat(col1.getColumnName()).isEqualTo(alias1);
        assertThat(col2.getColumnName()).isEqualTo(alias2);
    }
    
    // ========== Property 13: AVG with GROUP BY Transformation ==========
    
    @Property
    @Label("Property 13a: AVG per-chunk transformation generates SUM and COUNT")
    void avgPerChunkGeneratesSumAndCount(
            @ForAll("validColumnName") String columnName,
            @ForAll("validAlias") String alias) {
        
        Function avgFunc = createAvgFunction(columnName);
        
        List<SelectItem<?>> result = rewriter.rewriteForPerChunk(avgFunc, alias);
        
        // AVG produces two items: SUM and COUNT
        assertThat(result).hasSize(2);
        
        // First item is SUM with alias_sum
        SelectItem<?> sumItem = result.get(0);
        assertThat(sumItem.getExpression()).isInstanceOf(Function.class);
        Function sumFunc = (Function) sumItem.getExpression();
        assertThat(sumFunc.getName()).isEqualToIgnoringCase("SUM");
        assertThat(sumItem.getAlias().getName()).isEqualTo(alias + "_sum");
        
        // Second item is COUNT with alias_count
        SelectItem<?> countItem = result.get(1);
        assertThat(countItem.getExpression()).isInstanceOf(Function.class);
        Function countFunc = (Function) countItem.getExpression();
        assertThat(countFunc.getName()).isEqualToIgnoringCase("COUNT");
        assertThat(countItem.getAlias().getName()).isEqualTo(alias + "_count");
    }
    
    @Property
    @Label("Property 13b: AVG per-chunk SUM and COUNT reference same column")
    void avgPerChunkSumAndCountReferenceSameColumn(
            @ForAll("validColumnName") String columnName,
            @ForAll("validAlias") String alias) {
        
        Function avgFunc = createAvgFunction(columnName);
        
        List<SelectItem<?>> result = rewriter.rewriteForPerChunk(avgFunc, alias);
        
        Function sumFunc = (Function) result.get(0).getExpression();
        Function countFunc = (Function) result.get(1).getExpression();
        
        // Both should reference the same column
        Column sumCol = (Column) sumFunc.getParameters().get(0);
        Column countCol = (Column) countFunc.getParameters().get(0);
        assertThat(sumCol.getColumnName()).isEqualTo(columnName);
        assertThat(countCol.getColumnName()).isEqualTo(columnName);
    }
    
    @Property
    @Label("Property 13c: AVG combine transformation generates division of SUMs")
    void avgCombineGeneratesDivision(@ForAll("validAlias") String alias) {
        Function avgFunc = createAvgFunction("sales");
        
        SelectItem<?> result = rewriter.rewriteForCombine(avgFunc, alias);
        
        // Result should be a division expression
        assertThat(result.getExpression()).isInstanceOf(Division.class);
        assertThat(result.getAlias().getName()).isEqualTo(alias);
        
        Division division = (Division) result.getExpression();
        
        // Left side: SUM(alias_sum)
        assertThat(division.getLeftExpression()).isInstanceOf(Function.class);
        Function leftFunc = (Function) division.getLeftExpression();
        assertThat(leftFunc.getName()).isEqualToIgnoringCase("SUM");
        Column leftCol = (Column) leftFunc.getParameters().get(0);
        assertThat(leftCol.getColumnName()).isEqualTo(alias + "_sum");
        
        // Right side: SUM(alias_count)
        assertThat(division.getRightExpression()).isInstanceOf(Function.class);
        Function rightFunc = (Function) division.getRightExpression();
        assertThat(rightFunc.getName()).isEqualToIgnoringCase("SUM");
        Column rightCol = (Column) rightFunc.getParameters().get(0);
        assertThat(rightCol.getColumnName()).isEqualTo(alias + "_count");
    }
    
    @Property
    @Label("Property 13d: AVG transformation preserves original alias in combine")
    void avgTransformationPreservesOriginalAlias(@ForAll("validAlias") String originalAlias) {
        Function avgFunc = createAvgFunction("sales");
        
        // Per-chunk generates intermediate aliases
        List<SelectItem<?>> perChunkResult = rewriter.rewriteForPerChunk(avgFunc, originalAlias);
        assertThat(perChunkResult.get(0).getAlias().getName()).isEqualTo(originalAlias + "_sum");
        assertThat(perChunkResult.get(1).getAlias().getName()).isEqualTo(originalAlias + "_count");
        
        // Combine restores original alias
        SelectItem<?> combineResult = rewriter.rewriteForCombine(avgFunc, originalAlias);
        assertThat(combineResult.getAlias().getName()).isEqualTo(originalAlias);
    }
    
    // ========== Property 14: Multiple AVG Independence ==========
    
    @Property
    @Label("Property 14a: Multiple AVGs generate separate SUM/COUNT pairs")
    void multipleAvgsGenerateSeparatePairs(
            @ForAll("validColumnName") String col1,
            @ForAll("validColumnName") String col2,
            @ForAll("validAlias") String alias1,
            @ForAll("validAlias") String alias2) {
        
        Assume.that(!col1.equals(col2));
        Assume.that(!alias1.equals(alias2));
        
        Function avg1 = createAvgFunction(col1);
        Function avg2 = createAvgFunction(col2);
        
        List<SelectItem<?>> result1 = rewriter.rewriteForPerChunk(avg1, alias1);
        List<SelectItem<?>> result2 = rewriter.rewriteForPerChunk(avg2, alias2);
        
        // Each AVG produces 2 items
        assertThat(result1).hasSize(2);
        assertThat(result2).hasSize(2);
        
        // Aliases are different
        assertThat(result1.get(0).getAlias().getName()).isEqualTo(alias1 + "_sum");
        assertThat(result1.get(1).getAlias().getName()).isEqualTo(alias1 + "_count");
        assertThat(result2.get(0).getAlias().getName()).isEqualTo(alias2 + "_sum");
        assertThat(result2.get(1).getAlias().getName()).isEqualTo(alias2 + "_count");
        
        // Column references are different
        Function sum1 = (Function) result1.get(0).getExpression();
        Function sum2 = (Function) result2.get(0).getExpression();
        Column column1 = (Column) sum1.getParameters().get(0);
        Column column2 = (Column) sum2.getParameters().get(0);
        assertThat(column1.getColumnName()).isEqualTo(col1);
        assertThat(column2.getColumnName()).isEqualTo(col2);
    }
    
    @Property
    @Label("Property 14b: Multiple AVGs generate separate divisions in combine")
    void multipleAvgsGenerateSeparateDivisions(
            @ForAll("validAlias") String alias1,
            @ForAll("validAlias") String alias2) {
        
        Assume.that(!alias1.equals(alias2));
        
        Function avg1 = createAvgFunction("col1");
        Function avg2 = createAvgFunction("col2");
        
        SelectItem<?> result1 = rewriter.rewriteForCombine(avg1, alias1);
        SelectItem<?> result2 = rewriter.rewriteForCombine(avg2, alias2);
        
        // Both are divisions
        assertThat(result1.getExpression()).isInstanceOf(Division.class);
        assertThat(result2.getExpression()).isInstanceOf(Division.class);
        
        // Each has its own alias
        assertThat(result1.getAlias().getName()).isEqualTo(alias1);
        assertThat(result2.getAlias().getName()).isEqualTo(alias2);
        
        // Each references its own intermediate aliases
        Division div1 = (Division) result1.getExpression();
        Division div2 = (Division) result2.getExpression();
        
        Function sum1 = (Function) div1.getLeftExpression();
        Function sum2 = (Function) div2.getLeftExpression();
        Column col1 = (Column) sum1.getParameters().get(0);
        Column col2 = (Column) sum2.getParameters().get(0);
        assertThat(col1.getColumnName()).isEqualTo(alias1 + "_sum");
        assertThat(col2.getColumnName()).isEqualTo(alias2 + "_sum");
    }
    
    @Property
    @Label("Property 14c: AVG pairs do not interfere with each other")
    void avgPairsDoNotInterfere(
            @ForAll @IntRange(min = 2, max = 5) int numAvgs) {
        
        // Generate multiple AVG functions with different aliases
        for (int i = 0; i < numAvgs; i++) {
            String alias = "avg" + i;
            Function avgFunc = createAvgFunction("col" + i);
            
            List<SelectItem<?>> perChunkResult = rewriter.rewriteForPerChunk(avgFunc, alias);
            
            // Each should produce exactly 2 items with correct aliases
            assertThat(perChunkResult).hasSize(2);
            assertThat(perChunkResult.get(0).getAlias().getName()).isEqualTo(alias + "_sum");
            assertThat(perChunkResult.get(1).getAlias().getName()).isEqualTo(alias + "_count");
            
            SelectItem<?> combineResult = rewriter.rewriteForCombine(avgFunc, alias);
            
            // Combine should restore original alias
            assertThat(combineResult.getAlias().getName()).isEqualTo(alias);
        }
    }
    
    // ========== Property 15: MIN/MAX with GROUP BY Transformation ==========
    
    @Property
    @Label("Property 15a: MIN per-chunk transformation preserves MIN")
    void minPerChunkPreservesMin(
            @ForAll("validColumnName") String columnName,
            @ForAll("validAlias") String alias) {
        
        Function minFunc = createMinFunction(columnName);
        
        List<SelectItem<?>> result = rewriter.rewriteForPerChunk(minFunc, alias);
        
        assertThat(result).hasSize(1);
        SelectItem<?> item = result.get(0);
        assertThat(item.getExpression()).isInstanceOf(Function.class);
        
        Function func = (Function) item.getExpression();
        assertThat(func.getName()).isEqualToIgnoringCase("MIN");
        assertThat(item.getAlias().getName()).isEqualTo(alias);
        
        // Verify column reference
        Column col = (Column) func.getParameters().get(0);
        assertThat(col.getColumnName()).isEqualTo(columnName);
    }
    
    @Property
    @Label("Property 15b: MAX per-chunk transformation preserves MAX")
    void maxPerChunkPreservesMax(
            @ForAll("validColumnName") String columnName,
            @ForAll("validAlias") String alias) {
        
        Function maxFunc = createMaxFunction(columnName);
        
        List<SelectItem<?>> result = rewriter.rewriteForPerChunk(maxFunc, alias);
        
        assertThat(result).hasSize(1);
        SelectItem<?> item = result.get(0);
        assertThat(item.getExpression()).isInstanceOf(Function.class);
        
        Function func = (Function) item.getExpression();
        assertThat(func.getName()).isEqualToIgnoringCase("MAX");
        assertThat(item.getAlias().getName()).isEqualTo(alias);
        
        // Verify column reference
        Column col = (Column) func.getParameters().get(0);
        assertThat(col.getColumnName()).isEqualTo(columnName);
    }
    
    @Property
    @Label("Property 15c: MIN combine transformation converts to MIN of partial mins")
    void minCombineConvertsToMinOfMins(@ForAll("validAlias") String alias) {
        Function minFunc = createMinFunction("price");
        
        SelectItem<?> result = rewriter.rewriteForCombine(minFunc, alias);
        
        assertThat(result.getExpression()).isInstanceOf(Function.class);
        Function func = (Function) result.getExpression();
        assertThat(func.getName()).isEqualToIgnoringCase("MIN");
        assertThat(result.getAlias().getName()).isEqualTo(alias);
        
        // Verify it references the alias from per-chunk
        Column col = (Column) func.getParameters().get(0);
        assertThat(col.getColumnName()).isEqualTo(alias);
    }
    
    @Property
    @Label("Property 15d: MAX combine transformation converts to MAX of partial maxes")
    void maxCombineConvertsToMaxOfMaxes(@ForAll("validAlias") String alias) {
        Function maxFunc = createMaxFunction("price");
        
        SelectItem<?> result = rewriter.rewriteForCombine(maxFunc, alias);
        
        assertThat(result.getExpression()).isInstanceOf(Function.class);
        Function func = (Function) result.getExpression();
        assertThat(func.getName()).isEqualToIgnoringCase("MAX");
        assertThat(result.getAlias().getName()).isEqualTo(alias);
        
        // Verify it references the alias from per-chunk
        Column col = (Column) func.getParameters().get(0);
        assertThat(col.getColumnName()).isEqualTo(alias);
    }
    
    @Property
    @Label("Property 15e: MIN and MAX transformations are independent")
    void minMaxTransformationsAreIndependent(
            @ForAll("validColumnName") String col1,
            @ForAll("validColumnName") String col2,
            @ForAll("validAlias") String alias1,
            @ForAll("validAlias") String alias2) {
        
        Assume.that(!alias1.equals(alias2));
        
        Function minFunc = createMinFunction(col1);
        Function maxFunc = createMaxFunction(col2);
        
        List<SelectItem<?>> minResult = rewriter.rewriteForPerChunk(minFunc, alias1);
        List<SelectItem<?>> maxResult = rewriter.rewriteForPerChunk(maxFunc, alias2);
        
        // Each produces one item
        assertThat(minResult).hasSize(1);
        assertThat(maxResult).hasSize(1);
        
        // Correct function types
        Function minPerChunk = (Function) minResult.get(0).getExpression();
        Function maxPerChunk = (Function) maxResult.get(0).getExpression();
        assertThat(minPerChunk.getName()).isEqualToIgnoringCase("MIN");
        assertThat(maxPerChunk.getName()).isEqualToIgnoringCase("MAX");
        
        // Different aliases
        assertThat(minResult.get(0).getAlias().getName()).isEqualTo(alias1);
        assertThat(maxResult.get(0).getAlias().getName()).isEqualTo(alias2);
    }
    
    // ========== Helper Methods ==========
    
    private Function createCountStarFunction() {
        Function func = new Function();
        func.setName("COUNT");
        func.setAllColumns(true);
        return func;
    }
    
    private Function createCountColumnFunction(String columnName) {
        Function func = new Function();
        func.setName("COUNT");
        func.withParameters(new Column(columnName));
        return func;
    }
    
    private Function createSumFunction(String columnName) {
        Function func = new Function();
        func.setName("SUM");
        func.withParameters(new Column(columnName));
        return func;
    }
    
    private Function createAvgFunction(String columnName) {
        Function func = new Function();
        func.setName("AVG");
        func.withParameters(new Column(columnName));
        return func;
    }
    
    private Function createMinFunction(String columnName) {
        Function func = new Function();
        func.setName("MIN");
        func.withParameters(new Column(columnName));
        return func;
    }
    
    private Function createMaxFunction(String columnName) {
        Function func = new Function();
        func.setName("MAX");
        func.withParameters(new Column(columnName));
        return func;
    }
    
    // ========== Arbitraries ==========
    
    @Provide
    Arbitrary<String> validColumnName() {
        return Arbitraries.oneOf(
                Arbitraries.of("col1", "col2", "col3", "sales", "price", "quantity", "amount", "value"),
                Arbitraries.strings()
                        .alpha()
                        .ofMinLength(3)
                        .ofMaxLength(15)
                        .map(s -> "col_" + s)
        );
    }
    
    @Provide
    Arbitrary<String> validAlias() {
        return Arbitraries.oneOf(
                Arbitraries.of("total", "avg_sales", "max_price", "min_value", "count_items"),
                Arbitraries.strings()
                        .alpha()
                        .ofMinLength(3)
                        .ofMaxLength(15)
                        .map(s -> "alias_" + s)
        );
    }
}
