package com.amazon.aws.tray_app.source.query;

import net.jqwik.api.*;
import net.sf.jsqlparser.expression.Function;
import net.sf.jsqlparser.expression.operators.arithmetic.Division;
import net.sf.jsqlparser.schema.Column;
import net.sf.jsqlparser.statement.select.SelectItem;

import java.util.List;

import static org.assertj.core.api.Assertions.*;

/**
 * Property-based tests for {@link AggregationRewriter}: how it splits each
 * aggregate function into a per-chunk expression (run on each worker) and a
 * combine expression (run over the partial results).
 */
class AggregationRewriterPropertyTest {

    private final AggregationRewriter rewriter = new AggregationRewriter();

    // COUNT/SUM/MIN/MAX share one per-chunk shape: pass the same function
    // straight through, renamed to the caller's alias. AVG is the odd one out
    // (split into SUM+COUNT) and is tested separately below.

    @Property
    void perChunkPassesThroughSameFunctionWithGivenAlias(
            @ForAll("passThroughFunctionName") String funcName,
            @ForAll("validColumnName") String columnName,
            @ForAll("validAlias") String alias) {

        Function input = functionOf(funcName, columnName);
        List<SelectItem<?>> result = rewriter.rewriteForPerChunk(input, alias);

        assertThat(result).hasSize(1);
        Function output = (Function) result.get(0).getExpression();
        assertThat(output.getName()).isEqualToIgnoringCase(funcName);
        assertThat(result.get(0).getAlias().getName()).isEqualTo(alias);
        assertThat(((Column) output.getParameters().get(0)).getColumnName()).isEqualTo(columnName);
    }

    @Property
    void combineOfCountOrSumIsSumOfPartials(
            @ForAll("sumFamilyFunctionName") String funcName,
            @ForAll("validAlias") String alias) {

        SelectItem<?> result = rewriter.rewriteForCombine(functionOf(funcName, "col"), alias);

        Function combined = (Function) result.getExpression();
        assertThat(combined.getName()).isEqualToIgnoringCase("SUM");
        assertThat(result.getAlias().getName()).isEqualTo(alias);
        assertThat(((Column) combined.getParameters().get(0)).getColumnName()).isEqualTo(alias);
    }

    @Property
    void combineOfMinOrMaxIsSameFunctionOfPartials(
            @ForAll("minMaxFunctionName") String funcName,
            @ForAll("validAlias") String alias) {

        SelectItem<?> result = rewriter.rewriteForCombine(functionOf(funcName, "col"), alias);

        Function combined = (Function) result.getExpression();
        assertThat(combined.getName()).isEqualToIgnoringCase(funcName);
        assertThat(result.getAlias().getName()).isEqualTo(alias);
        assertThat(((Column) combined.getParameters().get(0)).getColumnName()).isEqualTo(alias);
    }

    @Property
    void countStarPerChunkAndCombinePreserveAllColumnsShape(@ForAll("validAlias") String alias) {
        Function countStar = new Function();
        countStar.setName("COUNT");
        countStar.setAllColumns(true);

        List<SelectItem<?>> perChunk = rewriter.rewriteForPerChunk(countStar, alias);
        assertThat(perChunk).hasSize(1);
        Function perChunkFunc = (Function) perChunk.get(0).getExpression();
        assertThat(perChunkFunc.getName()).isEqualToIgnoringCase("COUNT");
        assertThat(perChunkFunc.isAllColumns()).isTrue();
        assertThat(perChunk.get(0).getAlias().getName()).isEqualTo(alias);

        SelectItem<?> combine = rewriter.rewriteForCombine(countStar, alias);
        Function combineFunc = (Function) combine.getExpression();
        assertThat(combineFunc.getName()).isEqualToIgnoringCase("SUM");
        assertThat(((Column) combineFunc.getParameters().get(0)).getColumnName()).isEqualTo(alias);
        assertThat(combine.getAlias().getName()).isEqualTo(alias);
    }

    @Property
    void avgPerChunkSplitsIntoSumAndCountOverSameColumn(
            @ForAll("validColumnName") String columnName,
            @ForAll("validAlias") String alias) {

        List<SelectItem<?>> result = rewriter.rewriteForPerChunk(functionOf("AVG", columnName), alias);

        assertThat(result).hasSize(2);
        Function sum = (Function) result.get(0).getExpression();
        Function count = (Function) result.get(1).getExpression();
        assertThat(sum.getName()).isEqualToIgnoringCase("SUM");
        assertThat(count.getName()).isEqualToIgnoringCase("COUNT");
        assertThat(result.get(0).getAlias().getName()).isEqualTo(alias + "_sum");
        assertThat(result.get(1).getAlias().getName()).isEqualTo(alias + "_count");
        assertThat(((Column) sum.getParameters().get(0)).getColumnName()).isEqualTo(columnName);
        assertThat(((Column) count.getParameters().get(0)).getColumnName()).isEqualTo(columnName);
    }

    @Property
    void avgCombineDividesSumOfPartialSumsBySumOfPartialCounts(@ForAll("validAlias") String alias) {
        SelectItem<?> result = rewriter.rewriteForCombine(functionOf("AVG", "col"), alias);

        assertThat(result.getExpression()).isInstanceOf(Division.class);
        assertThat(result.getAlias().getName()).isEqualTo(alias);
        Division division = (Division) result.getExpression();

        Function numerator = (Function) division.getLeftExpression();
        Function denominator = (Function) division.getRightExpression();
        assertThat(numerator.getName()).isEqualToIgnoringCase("SUM");
        assertThat(denominator.getName()).isEqualToIgnoringCase("SUM");
        assertThat(((Column) numerator.getParameters().get(0)).getColumnName()).isEqualTo(alias + "_sum");
        assertThat(((Column) denominator.getParameters().get(0)).getColumnName()).isEqualTo(alias + "_count");
    }

    @Property
    void rewritingTwoDifferentAggregatesDoesNotCrossContaminate(
            @ForAll("passThroughFunctionName") String funcA,
            @ForAll("passThroughFunctionName") String funcB,
            @ForAll("validColumnName") String colA,
            @ForAll("validColumnName") String colB,
            @ForAll("validAlias") String aliasA,
            @ForAll("validAlias") String aliasB) {

        Assume.that(!colA.equals(colB));
        Assume.that(!aliasA.equals(aliasB));

        List<SelectItem<?>> resultA = rewriter.rewriteForPerChunk(functionOf(funcA, colA), aliasA);
        List<SelectItem<?>> resultB = rewriter.rewriteForPerChunk(functionOf(funcB, colB), aliasB);

        assertThat(resultA.get(0).getAlias().getName()).isEqualTo(aliasA);
        assertThat(resultB.get(0).getAlias().getName()).isEqualTo(aliasB);
        Column columnA = (Column) ((Function) resultA.get(0).getExpression()).getParameters().get(0);
        Column columnB = (Column) ((Function) resultB.get(0).getExpression()).getParameters().get(0);
        assertThat(columnA.getColumnName()).isEqualTo(colA);
        assertThat(columnB.getColumnName()).isEqualTo(colB);
    }

    @Property
    void rewritingTwoAvgsDoesNotCrossContaminate(
            @ForAll("validColumnName") String colA,
            @ForAll("validColumnName") String colB,
            @ForAll("validAlias") String aliasA,
            @ForAll("validAlias") String aliasB) {

        Assume.that(!aliasA.equals(aliasB));

        List<SelectItem<?>> resultA = rewriter.rewriteForPerChunk(functionOf("AVG", colA), aliasA);
        List<SelectItem<?>> resultB = rewriter.rewriteForPerChunk(functionOf("AVG", colB), aliasB);

        assertThat(resultA.get(0).getAlias().getName()).isEqualTo(aliasA + "_sum");
        assertThat(resultA.get(1).getAlias().getName()).isEqualTo(aliasA + "_count");
        assertThat(resultB.get(0).getAlias().getName()).isEqualTo(aliasB + "_sum");
        assertThat(resultB.get(1).getAlias().getName()).isEqualTo(aliasB + "_count");

        SelectItem<?> combineA = rewriter.rewriteForCombine(functionOf("AVG", colA), aliasA);
        SelectItem<?> combineB = rewriter.rewriteForCombine(functionOf("AVG", colB), aliasB);
        assertThat(combineA.getAlias().getName()).isEqualTo(aliasA);
        assertThat(combineB.getAlias().getName()).isEqualTo(aliasB);
    }

    private Function functionOf(String name, String columnName) {
        Function func = new Function();
        func.setName(name);
        func.withParameters(new Column(columnName));
        return func;
    }

    @Provide
    Arbitrary<String> passThroughFunctionName() {
        return Arbitraries.of("COUNT", "SUM", "MIN", "MAX");
    }

    @Provide
    Arbitrary<String> sumFamilyFunctionName() {
        return Arbitraries.of("COUNT", "SUM");
    }

    @Provide
    Arbitrary<String> minMaxFunctionName() {
        return Arbitraries.of("MIN", "MAX");
    }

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
