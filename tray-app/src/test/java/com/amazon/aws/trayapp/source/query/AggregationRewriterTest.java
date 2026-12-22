package com.amazon.aws.trayapp.source.query;

import net.sf.jsqlparser.expression.Function;
import net.sf.jsqlparser.expression.operators.arithmetic.Division;
import net.sf.jsqlparser.schema.Column;
import net.sf.jsqlparser.statement.select.SelectItem;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.util.List;

import static org.assertj.core.api.Assertions.*;

/**
 * Tests for {@link AggregationRewriter}: how it splits each aggregate
 * function into a per-chunk expression (run on each worker) and a combine
 * expression (run over the partial results).
 *
 * <p>Function names and column/alias identifiers are fixed examples rather
 * than generated values - the rewriter treats column/alias text as opaque
 * pass-through strings, and the function-name space (COUNT/SUM/MIN/MAX/AVG)
 * is small and fully enumerated by {@code @ValueSource} below, so plain
 * parameterized cases give exactly the same coverage as property-based
 * generation here, with far less ceremony.
 */
class AggregationRewriterTest {

    private final AggregationRewriter rewriter = new AggregationRewriter();

    // COUNT/SUM/MIN/MAX share one per-chunk shape: pass the same function
    // straight through, renamed to the caller's alias. AVG is the odd one out
    // (split into SUM+COUNT) and is tested separately below.

    @ParameterizedTest
    @ValueSource(strings = {"COUNT", "SUM", "MIN", "MAX"})
    void perChunkPassesThroughSameFunctionWithGivenAlias(String funcName) {
        Function input = functionOf(funcName, "sales");
        List<SelectItem<?>> result = rewriter.rewriteForPerChunk(input, "total");

        assertThat(result).hasSize(1);
        Function output = (Function) result.get(0).getExpression();
        assertThat(output.getName()).isEqualToIgnoringCase(funcName);
        assertThat(result.get(0).getAlias().getName()).isEqualTo("\"total\"");
        assertThat(((Column) output.getParameters().get(0)).getColumnName()).isEqualTo("sales");
    }

    @ParameterizedTest
    @ValueSource(strings = {"COUNT", "SUM"})
    void combineOfCountOrSumIsSumOfPartials(String funcName) {
        SelectItem<?> result = rewriter.rewriteForCombine(functionOf(funcName, "col"), "total");

        Function combined = (Function) result.getExpression();
        assertThat(combined.getName()).isEqualToIgnoringCase("SUM");
        assertThat(result.getAlias().getName()).isEqualTo("\"total\"");
        assertThat(((Column) combined.getParameters().get(0)).getColumnName()).isEqualTo("\"total\"");
    }

    @ParameterizedTest
    @ValueSource(strings = {"MIN", "MAX"})
    void combineOfMinOrMaxIsSameFunctionOfPartials(String funcName) {
        SelectItem<?> result = rewriter.rewriteForCombine(functionOf(funcName, "col"), "total");

        Function combined = (Function) result.getExpression();
        assertThat(combined.getName()).isEqualToIgnoringCase(funcName);
        assertThat(result.getAlias().getName()).isEqualTo("\"total\"");
        assertThat(((Column) combined.getParameters().get(0)).getColumnName()).isEqualTo("\"total\"");
    }

    @Test
    void countStarPerChunkAndCombinePreserveAllColumnsShape() {
        Function countStar = new Function();
        countStar.setName("COUNT");
        countStar.setAllColumns(true);

        List<SelectItem<?>> perChunk = rewriter.rewriteForPerChunk(countStar, "total");
        assertThat(perChunk).hasSize(1);
        Function perChunkFunc = (Function) perChunk.get(0).getExpression();
        assertThat(perChunkFunc.getName()).isEqualToIgnoringCase("COUNT");
        assertThat(perChunkFunc.isAllColumns()).isTrue();
        assertThat(perChunk.get(0).getAlias().getName()).isEqualTo("\"total\"");

        SelectItem<?> combine = rewriter.rewriteForCombine(countStar, "total");
        Function combineFunc = (Function) combine.getExpression();
        assertThat(combineFunc.getName()).isEqualToIgnoringCase("SUM");
        assertThat(((Column) combineFunc.getParameters().get(0)).getColumnName()).isEqualTo("\"total\"");
        assertThat(combine.getAlias().getName()).isEqualTo("\"total\"");
    }

    @Test
    void avgPerChunkSplitsIntoSumAndCountOverSameColumn() {
        List<SelectItem<?>> result = rewriter.rewriteForPerChunk(functionOf("AVG", "sales"), "avg_sales");

        assertThat(result).hasSize(2);
        Function sum = (Function) result.get(0).getExpression();
        Function count = (Function) result.get(1).getExpression();
        assertThat(sum.getName()).isEqualToIgnoringCase("SUM");
        assertThat(count.getName()).isEqualToIgnoringCase("COUNT");
        assertThat(result.get(0).getAlias().getName()).isEqualTo("\"avg_sales_sum\"");
        assertThat(result.get(1).getAlias().getName()).isEqualTo("\"avg_sales_count\"");
        assertThat(((Column) sum.getParameters().get(0)).getColumnName()).isEqualTo("sales");
        assertThat(((Column) count.getParameters().get(0)).getColumnName()).isEqualTo("sales");
    }

    @Test
    void avgCombineDividesSumOfPartialSumsBySumOfPartialCounts() {
        SelectItem<?> result = rewriter.rewriteForCombine(functionOf("AVG", "col"), "avg_sales");

        assertThat(result.getExpression()).isInstanceOf(Division.class);
        assertThat(result.getAlias().getName()).isEqualTo("\"avg_sales\"");
        Division division = (Division) result.getExpression();

        Function numerator = (Function) division.getLeftExpression();
        Function denominator = (Function) division.getRightExpression();
        assertThat(numerator.getName()).isEqualToIgnoringCase("SUM");
        assertThat(denominator.getName()).isEqualToIgnoringCase("SUM");
        assertThat(((Column) numerator.getParameters().get(0)).getColumnName()).isEqualTo("\"avg_sales_sum\"");
        assertThat(((Column) denominator.getParameters().get(0)).getColumnName()).isEqualTo("\"avg_sales_count\"");
    }

    @Test
    void rewritingTwoDifferentAggregatesDoesNotCrossContaminate() {
        List<SelectItem<?>> resultA = rewriter.rewriteForPerChunk(functionOf("SUM", "price"), "total_price");
        List<SelectItem<?>> resultB = rewriter.rewriteForPerChunk(functionOf("MAX", "quantity"), "max_quantity");

        assertThat(resultA.get(0).getAlias().getName()).isEqualTo("\"total_price\"");
        assertThat(resultB.get(0).getAlias().getName()).isEqualTo("\"max_quantity\"");
        Column columnA = (Column) ((Function) resultA.get(0).getExpression()).getParameters().get(0);
        Column columnB = (Column) ((Function) resultB.get(0).getExpression()).getParameters().get(0);
        assertThat(columnA.getColumnName()).isEqualTo("price");
        assertThat(columnB.getColumnName()).isEqualTo("quantity");
    }

    @Test
    void rewritingTwoAvgsDoesNotCrossContaminate() {
        List<SelectItem<?>> resultA = rewriter.rewriteForPerChunk(functionOf("AVG", "price"), "avg_price");
        List<SelectItem<?>> resultB = rewriter.rewriteForPerChunk(functionOf("AVG", "quantity"), "avg_quantity");

        assertThat(resultA.get(0).getAlias().getName()).isEqualTo("\"avg_price_sum\"");
        assertThat(resultA.get(1).getAlias().getName()).isEqualTo("\"avg_price_count\"");
        assertThat(resultB.get(0).getAlias().getName()).isEqualTo("\"avg_quantity_sum\"");
        assertThat(resultB.get(1).getAlias().getName()).isEqualTo("\"avg_quantity_count\"");

        SelectItem<?> combineA = rewriter.rewriteForCombine(functionOf("AVG", "price"), "avg_price");
        SelectItem<?> combineB = rewriter.rewriteForCombine(functionOf("AVG", "quantity"), "avg_quantity");
        assertThat(combineA.getAlias().getName()).isEqualTo("\"avg_price\"");
        assertThat(combineB.getAlias().getName()).isEqualTo("\"avg_quantity\"");
    }

    private Function functionOf(String name, String columnName) {
        Function func = new Function();
        func.setName(name);
        func.withParameters(new Column(columnName));
        return func;
    }
}
