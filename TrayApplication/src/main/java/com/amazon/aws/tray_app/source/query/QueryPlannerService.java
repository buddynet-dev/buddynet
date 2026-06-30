package com.amazon.aws.tray_app.source.query;

import com.amazon.aws.tray_app.source.query.dto.PlanningRequest;
import com.amazon.aws.tray_app.source.query.dto.PlanningResult;
import com.amazon.aws.tray_app.source.query.exception.InvalidSqlException;
import com.amazon.aws.tray_app.source.query.exception.NonParallelizableException;
import com.amazon.aws.tray_app.source.query.validation.QueryValidatorService;
import com.amazon.aws.tray_app.source.schema.SchemaValidationException;
import net.sf.jsqlparser.JSQLParserException;
import net.sf.jsqlparser.expression.Alias;
import net.sf.jsqlparser.expression.Expression;
import net.sf.jsqlparser.expression.Function;
import net.sf.jsqlparser.parser.CCJSqlParserUtil;
import net.sf.jsqlparser.schema.Column;
import net.sf.jsqlparser.schema.Table;
import net.sf.jsqlparser.statement.Statement;
import net.sf.jsqlparser.statement.select.AllColumns;
import net.sf.jsqlparser.statement.select.GroupByElement;
import net.sf.jsqlparser.statement.select.PlainSelect;
import net.sf.jsqlparser.statement.select.Select;
import net.sf.jsqlparser.statement.select.SelectItem;
import com.amazon.aws.tray_app.config.WorkerProperties;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.List;

/**
 * Converts a validated user SELECT query into the two SQL statements used by
 * distributed execution: per-chunk worker SQL and final combine SQL.
 */
@Service
public class QueryPlannerService {

    private static final Logger log = LoggerFactory.getLogger(QueryPlannerService.class);

    private final QueryValidatorService queryValidatorService;
    private final AggregationRewriter aggregationRewriter;
    private final boolean workerPresortingEnabled;

    @Autowired
    public QueryPlannerService(QueryValidatorService queryValidatorService,
                               AggregationRewriter aggregationRewriter,
                               WorkerProperties workerProperties) {
        this(queryValidatorService, aggregationRewriter, workerProperties.getPresorting().isEnabled());
    }

    QueryPlannerService(QueryValidatorService queryValidatorService,
                        AggregationRewriter aggregationRewriter,
                        boolean workerPresortingEnabled) {
        this.queryValidatorService = queryValidatorService;
        this.aggregationRewriter = aggregationRewriter;
        this.workerPresortingEnabled = workerPresortingEnabled;
        log.info("Worker pre-sorting: {}",
                workerPresortingEnabled ? "ENABLED" : "DISABLED");
    }

    public PlanningResult plan(PlanningRequest request)
            throws InvalidSqlException, NonParallelizableException, SchemaValidationException {

        log.info("Planning query for distributed execution");
        queryValidatorService.validate(request.sql(), request.schema());

        PlainSelect originalQuery = parseQuery(request.sql());
        boolean hasAggregation = hasAggregation(originalQuery);

        PlainSelect perChunkQuery;
        PlainSelect combineQuery;

        if (hasAggregation) {
            perChunkQuery = transformAggregationForPerChunk(originalQuery);
            combineQuery = transformAggregationForCombine(originalQuery);
        } else {
            perChunkQuery = transformSimpleSelectForPerChunk(originalQuery);
            combineQuery = transformSimpleSelectForCombine(originalQuery);
        }

        String perChunkSql = perChunkQuery.toString();
        String combineSql = combineQuery.toString();

        log.info("Query planning completed successfully");
        log.debug("Per-chunk SQL: {}", perChunkSql);
        log.debug("Combine SQL: {}", combineSql);

        return new PlanningResult(perChunkSql, combineSql);
    }

    private PlainSelect parseQuery(String sql) throws InvalidSqlException {
        try {
            Statement statement = CCJSqlParserUtil.parse(sql);
            Select select = (Select) statement;
            return select.getPlainSelect();
        } catch (JSQLParserException e) {
            throw new InvalidSqlException("Failed to parse SQL: " + e.getMessage(), e);
        }
    }

    private boolean hasAggregation(PlainSelect query) {
        for (SelectItem<?> item : query.getSelectItems()) {
            if (item instanceof SelectItem) {
                Expression expr = ((SelectItem<?>) item).getExpression();
                if (containsAggregation(expr)) return true;
            }
        }
        return false;
    }

    private boolean containsAggregation(Expression expr) {
        if (expr instanceof Function) {
            String name = ((Function) expr).getName().toUpperCase();
            return name.equals("COUNT") || name.equals("SUM") ||
                   name.equals("AVG") || name.equals("MIN") || name.equals("MAX");
        }
        return false;
    }

    private List<SelectItem<?>> buildGroupBySelectItems(GroupByElement groupBy) {
        List<SelectItem<?>> items = new ArrayList<>();

        if (groupBy != null && groupBy.getGroupByExpressionList() != null) {
            for (Object exprObj : groupBy.getGroupByExpressionList().getExpressions()) {
                Expression expr = (Expression) exprObj;
                SelectItem<?> item = new SelectItem<>(expr);
                if (expr instanceof Column) {
                    Column col = (Column) expr;
                    item.setAlias(new Alias(col.getColumnName(), true));
                }
                items.add(item);
            }
        }

        return items;
    }

    private PlainSelect transformSimpleSelectForPerChunk(PlainSelect original) {
        PlainSelect perChunk = new PlainSelect();
        perChunk.setSelectItems(new ArrayList<>(original.getSelectItems()));
        perChunk.setFromItem(new Table("input_table"));
        perChunk.setWhere(original.getWhere());
        if (original.getGroupBy() != null) perChunk.setGroupByElement(original.getGroupBy());
        if (workerPresortingEnabled && original.getOrderByElements() != null) {
            perChunk.setOrderByElements(new ArrayList<>(original.getOrderByElements()));
        }
        return perChunk;
    }

    private PlainSelect transformSimpleSelectForCombine(PlainSelect original) {
        PlainSelect combine = new PlainSelect();
        if (original.getGroupBy() != null) {
            combine.setSelectItems(new ArrayList<>(original.getSelectItems()));
            combine.setGroupByElement(original.getGroupBy());
        } else {
            combine.addSelectItem(new AllColumns());
        }
        combine.setFromItem(new Table("partial_results"));
        if (original.getOrderByElements() != null) {
            combine.setOrderByElements(new ArrayList<>(original.getOrderByElements()));
        }
        return combine;
    }

    private PlainSelect transformAggregationForPerChunk(PlainSelect original) {
        PlainSelect perChunk = new PlainSelect();
        List<SelectItem<?>> items = new ArrayList<>();

        items.addAll(buildGroupBySelectItems(original.getGroupBy()));

        for (SelectItem<?> item : original.getSelectItems()) {
            if (item instanceof SelectItem) {
                Expression expr = ((SelectItem<?>) item).getExpression();
                if (expr instanceof Function) {
                    items.addAll(aggregationRewriter.rewriteForPerChunk((Function) expr, getAlias(item, (Function) expr)));
                } else if (original.getGroupBy() == null) {
                    items.add(item);
                }
            }
        }

        perChunk.setSelectItems(items);
        perChunk.setFromItem(new Table("input_table"));
        perChunk.setWhere(original.getWhere());
        if (original.getGroupBy() != null) perChunk.setGroupByElement(original.getGroupBy());
        if (workerPresortingEnabled && original.getOrderByElements() != null) {
            perChunk.setOrderByElements(new ArrayList<>(original.getOrderByElements()));
        }
        return perChunk;
    }

    private PlainSelect transformAggregationForCombine(PlainSelect original) {
        PlainSelect combine = new PlainSelect();
        List<SelectItem<?>> items = new ArrayList<>();

        items.addAll(buildGroupBySelectItems(original.getGroupBy()));

        for (SelectItem<?> item : original.getSelectItems()) {
            if (item instanceof SelectItem) {
                Expression expr = ((SelectItem<?>) item).getExpression();
                if (expr instanceof Function) {
                    items.add(aggregationRewriter.rewriteForCombine((Function) expr, getAlias(item, (Function) expr)));
                } else if (original.getGroupBy() == null) {
                    items.add(item);
                }
            }
        }

        combine.setSelectItems(items);
        combine.setFromItem(new Table("partial_results"));
        if (original.getGroupBy() != null) combine.setGroupByElement(original.getGroupBy());
        if (original.getOrderByElements() != null) combine.setOrderByElements(new ArrayList<>(original.getOrderByElements()));
        return combine;
    }

    private String getAlias(SelectItem<?> item, Function func) {
        if (item.getAlias() != null) return unquoteIdentifier(item.getAlias().getName());
        String funcName = func.getName().toLowerCase();
        if (func.getParameters() != null && !func.getParameters().isEmpty()) {
            Object p = func.getParameters().get(0);
            if (p instanceof Column) return funcName + "_" + unquoteIdentifier(((Column) p).getColumnName());
        }
        return funcName;
    }

    private String unquoteIdentifier(String identifier) {
        if (identifier == null || identifier.length() < 2) {
            return identifier;
        }
        if (identifier.startsWith("\"") && identifier.endsWith("\"")) {
            return identifier.substring(1, identifier.length() - 1).replace("\"\"", "\"");
        }
        return identifier;
    }
}
