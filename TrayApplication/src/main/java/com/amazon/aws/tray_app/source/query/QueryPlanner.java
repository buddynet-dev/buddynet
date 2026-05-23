package com.amazon.aws.tray_app.source.query;

import com.amazon.aws.tray_app.source.query.dto.CsvSchema;
import com.amazon.aws.tray_app.source.query.dto.PlanningRequest;
import com.amazon.aws.tray_app.source.query.dto.PlanningResult;
import com.amazon.aws.tray_app.source.query.exception.InvalidSqlException;
import com.amazon.aws.tray_app.source.query.exception.NonParallelizableException;
import com.amazon.aws.tray_app.source.query.exception.SchemaValidationException;
import net.sf.jsqlparser.JSQLParserException;
import net.sf.jsqlparser.expression.Alias;
import net.sf.jsqlparser.expression.Expression;
import net.sf.jsqlparser.expression.Function;
import net.sf.jsqlparser.parser.CCJSqlParserUtil;
import net.sf.jsqlparser.schema.Column;
import net.sf.jsqlparser.schema.Table;
import net.sf.jsqlparser.statement.Statement;
import net.sf.jsqlparser.statement.select.*;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.List;

/**
 * Main query planner that transforms a single SQL query into two queries
 * for distributed execution: per_chunk_sql (for workers) and combine_sql (for merging).
 * 
 * Combines parsing, transformation, and SQL generation into a single component.
 */
@Component
public class QueryPlanner {
    
    private static final Logger log = LoggerFactory.getLogger(QueryPlanner.class);
    
    private final QueryValidator validator;
    private final AggregationRewriter aggregationRewriter;
    
    public QueryPlanner(QueryValidator validator) {
        this.validator = validator;
        this.aggregationRewriter = new AggregationRewriter();
    }
    
    /**
     * Plans a SQL query for distributed execution.
     * 
     * @param request the planning request containing SQL and schema
     * @return the planning result with per-chunk and combine SQL
     * @throws InvalidSqlException if SQL syntax is invalid
     * @throws NonParallelizableException if query cannot be parallelized
     * @throws SchemaValidationException if column references are invalid
     */
    public PlanningResult plan(PlanningRequest request) 
            throws InvalidSqlException, NonParallelizableException, SchemaValidationException {
        
        log.info("Planning query for distributed execution");
        
        // Step 1: Validate
        validator.validate(request.getSql(), request.getSchema());
        
        // Step 2: Parse
        PlainSelect originalQuery = parseQuery(request.getSql());
        
        // Step 3: Transform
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
        
        // Step 4: Generate SQL strings
        String perChunkSql = perChunkQuery.toString();
        String combineSql = combineQuery.toString();
        
        log.info("Query planning completed successfully");
        log.debug("Per-chunk SQL: {}", perChunkSql);
        log.debug("Combine SQL: {}", combineSql);
        
        return new PlanningResult(perChunkSql, combineSql);
    }
    
    /**
     * Parses SQL string into JSqlParser AST.
     */
    private PlainSelect parseQuery(String sql) throws InvalidSqlException {
        try {
            Statement statement = CCJSqlParserUtil.parse(sql);
            Select select = (Select) statement;
            return select.getPlainSelect();
        } catch (JSQLParserException e) {
            throw new InvalidSqlException("Failed to parse SQL: " + e.getMessage(), e);
        }
    }
    
    /**
     * Checks if the query contains aggregation functions.
     */
    private boolean hasAggregation(PlainSelect query) {
        for (SelectItem<?> item : query.getSelectItems()) {
            if (item instanceof SelectItem) {
                Expression expr = ((SelectItem<?>) item).getExpression();
                if (containsAggregation(expr)) {
                    return true;
                }
            }
        }
        return false;
    }
    
    /**
     * Recursively checks if an expression contains an aggregation function.
     */
    private boolean containsAggregation(Expression expr) {
        if (expr instanceof Function) {
            Function func = (Function) expr;
            String funcName = func.getName().toUpperCase();
            return funcName.equals("COUNT") || funcName.equals("SUM") || 
                   funcName.equals("AVG") || funcName.equals("MIN") || funcName.equals("MAX");
        }
        return false;
    }
    
    /**
     * Transforms a simple SELECT query for per-chunk execution.
     * The query stays identical (with WHERE clause).
     */
    private PlainSelect transformSimpleSelectForPerChunk(PlainSelect original) {
        PlainSelect perChunk = new PlainSelect();
        
        // Copy SELECT items
        perChunk.setSelectItems(new ArrayList<>(original.getSelectItems()));
        
        // Set FROM to input_table
        perChunk.setFromItem(new Table("input_table"));
        
        // Copy WHERE clause
        perChunk.setWhere(original.getWhere());
        
        // No GROUP BY, no ORDER BY for simple SELECT
        
        return perChunk;
    }
    
    /**
     * Transforms a simple SELECT query for combine execution.
     * Uses SELECT * and applies ORDER BY.
     */
    private PlainSelect transformSimpleSelectForCombine(PlainSelect original) {
        PlainSelect combine = new PlainSelect();
        
        // SELECT *
        combine.addSelectItem(new AllColumns());
        
        // FROM partial_results
        combine.setFromItem(new Table("partial_results"));
        
        // Copy ORDER BY
        if (original.getOrderByElements() != null) {
            combine.setOrderByElements(new ArrayList<>(original.getOrderByElements()));
        }
        
        return combine;
    }
    
    /**
     * Transforms an aggregation query for per-chunk execution.
     */
    private PlainSelect transformAggregationForPerChunk(PlainSelect original) {
        PlainSelect perChunk = new PlainSelect();
        List<SelectItem<?>> perChunkItems = new ArrayList<>();
        
        // Add GROUP BY columns first
        if (original.getGroupBy() != null) {
            GroupByElement groupBy = original.getGroupBy();
            if (groupBy.getGroupByExpressionList() != null) {
                for (Object exprObj : groupBy.getGroupByExpressionList().getExpressions()) {
                    Expression expr = (Expression) exprObj;
                    SelectItem<?> item = new SelectItem<>(expr);
                    // Preserve alias if it's a column
                    if (expr instanceof Column) {
                        Column col = (Column) expr;
                        item.setAlias(new Alias(col.getColumnName(), false));
                    }
                    perChunkItems.add(item);
                }
            }
        }
        
        // Transform aggregations
        for (SelectItem<?> item : original.getSelectItems()) {
            if (item instanceof SelectItem) {
                Expression expr = ((SelectItem<?>) item).getExpression();
                
                if (expr instanceof Function) {
                    Function func = (Function) expr;
                    String alias = getAlias(item, func);
                    
                    // Use AggregationRewriter to transform
                    List<SelectItem<?>> rewritten = aggregationRewriter.rewriteForPerChunk(func, alias);
                    perChunkItems.addAll(rewritten);
                } else if (original.getGroupBy() == null) {
                    // Non-aggregation column without GROUP BY (pass through)
                    perChunkItems.add(item);
                }
                // Non-aggregation columns with GROUP BY are already added above
            }
        }
        
        perChunk.setSelectItems(perChunkItems);
        perChunk.setFromItem(new Table("input_table"));
        perChunk.setWhere(original.getWhere());
        
        // Copy GROUP BY
        if (original.getGroupBy() != null) {
            perChunk.setGroupByElement(original.getGroupBy());
        }
        
        return perChunk;
    }
    
    /**
     * Transforms an aggregation query for combine execution.
     */
    private PlainSelect transformAggregationForCombine(PlainSelect original) {
        PlainSelect combine = new PlainSelect();
        List<SelectItem<?>> combineItems = new ArrayList<>();
        
        // Add GROUP BY columns first
        if (original.getGroupBy() != null) {
            GroupByElement groupBy = original.getGroupBy();
            if (groupBy.getGroupByExpressionList() != null) {
                for (Object exprObj : groupBy.getGroupByExpressionList().getExpressions()) {
                    Expression expr = (Expression) exprObj;
                    SelectItem<?> item = new SelectItem<>(expr);
                    // Preserve alias if it's a column
                    if (expr instanceof Column) {
                        Column col = (Column) expr;
                        item.setAlias(new Alias(col.getColumnName(), false));
                    }
                    combineItems.add(item);
                }
            }
        }
        
        // Transform aggregations
        for (SelectItem<?> item : original.getSelectItems()) {
            if (item instanceof SelectItem) {
                Expression expr = ((SelectItem<?>) item).getExpression();
                
                if (expr instanceof Function) {
                    Function func = (Function) expr;
                    String alias = getAlias(item, func);
                    
                    // Use AggregationRewriter to transform
                    SelectItem<?> rewritten = aggregationRewriter.rewriteForCombine(func, alias);
                    combineItems.add(rewritten);
                } else if (original.getGroupBy() == null) {
                    // Non-aggregation column without GROUP BY (pass through)
                    combineItems.add(item);
                }
                // Non-aggregation columns with GROUP BY are already added above
            }
        }
        
        combine.setSelectItems(combineItems);
        combine.setFromItem(new Table("partial_results"));
        
        // Copy GROUP BY
        if (original.getGroupBy() != null) {
            combine.setGroupByElement(original.getGroupBy());
        }
        
        // Copy ORDER BY
        if (original.getOrderByElements() != null) {
            combine.setOrderByElements(new ArrayList<>(original.getOrderByElements()));
        }
        
        return combine;
    }
    
    /**
     * Gets the alias for a select item, generating one if needed.
     */
    private String getAlias(SelectItem<?> item, Function func) {
        if (item.getAlias() != null) {
            return item.getAlias().getName();
        }
        
        // Generate alias from function: COUNT(*) -> count, SUM(sales) -> sum_sales
        String funcName = func.getName().toLowerCase();
        if (func.getParameters() != null && !func.getParameters().isEmpty()) {
            Object paramObj = func.getParameters().get(0);
            if (paramObj instanceof Column) {
                Column col = (Column) paramObj;
                return funcName + "_" + col.getColumnName();
            }
        }
        
        return funcName;
    }
}
