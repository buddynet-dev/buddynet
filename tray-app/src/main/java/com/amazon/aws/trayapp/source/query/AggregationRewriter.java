package com.amazon.aws.trayapp.source.query;

import net.sf.jsqlparser.expression.Alias;
import net.sf.jsqlparser.expression.Function;
import net.sf.jsqlparser.expression.operators.arithmetic.Division;
import net.sf.jsqlparser.schema.Column;
import net.sf.jsqlparser.statement.select.SelectItem;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.List;

import static com.amazon.aws.trayapp.source.query.validation.SqlIdentifierUtils.quote;

/**
 * Rewrites aggregate functions so partial worker results can be merged into
 * the same result a single-node SQL query would produce.
 */
@Component
public class AggregationRewriter {

    public List<SelectItem<?>> rewriteForPerChunk(Function function, String alias) {
        List<SelectItem<?>> result = new ArrayList<>();
        String funcName = function.getName().toUpperCase();

        switch (funcName) {
            case "COUNT":
            case "SUM":
            case "MIN":
            case "MAX":
                Function perChunkFunc = new Function();
                perChunkFunc.setName(funcName);
                perChunkFunc.setParameters(function.getParameters());
                perChunkFunc.setAllColumns(function.isAllColumns());
                SelectItem<?> item = new SelectItem<>(perChunkFunc);
                item.setAlias(new Alias(quote(alias), true));
                result.add(item);
                break;
            case "AVG":
                Function sumFunc = new Function();
                sumFunc.setName("SUM");
                sumFunc.setParameters(function.getParameters());
                sumFunc.setAllColumns(function.isAllColumns());
                SelectItem<?> sumItem = new SelectItem<>(sumFunc);
                sumItem.setAlias(new Alias(quote(alias + "_sum"), true));
                result.add(sumItem);
                Function countFunc = new Function();
                countFunc.setName("COUNT");
                countFunc.setParameters(function.getParameters());
                countFunc.setAllColumns(function.isAllColumns());
                SelectItem<?> countItem = new SelectItem<>(countFunc);
                countItem.setAlias(new Alias(quote(alias + "_count"), true));
                result.add(countItem);
                break;
            default:
                throw new IllegalArgumentException("Unsupported: " + funcName);
        }
        return result;
    }

    public SelectItem<?> rewriteForCombine(Function function, String alias) {
        String funcName = function.getName().toUpperCase();
        switch (funcName) {
            case "COUNT":
            case "SUM":
                Function sumFunc = new Function();
                sumFunc.setName("SUM");
                sumFunc.withParameters(new Column(quote(alias)));
                SelectItem<?> item = new SelectItem<>(sumFunc);
                item.setAlias(new Alias(quote(alias), true));
                return item;
            case "MIN":
            case "MAX":
                Function minMaxFunc = new Function();
                minMaxFunc.setName(funcName);
                minMaxFunc.withParameters(new Column(quote(alias)));
                SelectItem<?> minMaxItem = new SelectItem<>(minMaxFunc);
                minMaxItem.setAlias(new Alias(quote(alias), true));
                return minMaxItem;
            case "AVG":
                Function sumOfSum = new Function();
                sumOfSum.setName("SUM");
                sumOfSum.withParameters(new Column(quote(alias + "_sum")));
                Function sumOfCount = new Function();
                sumOfCount.setName("SUM");
                sumOfCount.withParameters(new Column(quote(alias + "_count")));
                Division division = new Division();
                division.setLeftExpression(sumOfSum);
                division.setRightExpression(sumOfCount);
                SelectItem<?> avgItem = new SelectItem<>(division);
                avgItem.setAlias(new Alias(quote(alias), true));
                return avgItem;
            default:
                throw new IllegalArgumentException("Unsupported: " + funcName);
        }
    }
}
