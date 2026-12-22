package com.amazon.aws.trayapp.source.query;

import com.amazon.aws.trayapp.source.query.dto.PlanningRequest;
import com.amazon.aws.trayapp.source.query.dto.PlanningResult;
import com.amazon.aws.trayapp.source.query.exception.InvalidSqlException;
import com.amazon.aws.trayapp.source.query.exception.NonParallelizableException;
import com.amazon.aws.trayapp.source.query.validation.ExpressionReferences;
import com.amazon.aws.trayapp.source.query.validation.QueryValidatorService;
import com.amazon.aws.trayapp.source.schema.SchemaValidationException;
import net.sf.jsqlparser.JSQLParserException;
import net.sf.jsqlparser.expression.Alias;
import net.sf.jsqlparser.expression.Expression;
import net.sf.jsqlparser.expression.Function;
import net.sf.jsqlparser.expression.LongValue;
import net.sf.jsqlparser.parser.CCJSqlParserUtil;
import net.sf.jsqlparser.schema.Column;
import net.sf.jsqlparser.schema.Table;
import net.sf.jsqlparser.statement.Statement;
import net.sf.jsqlparser.statement.select.AllColumns;
import net.sf.jsqlparser.statement.select.OrderByElement;
import net.sf.jsqlparser.statement.select.PlainSelect;
import net.sf.jsqlparser.statement.select.Select;
import net.sf.jsqlparser.statement.select.SelectItem;
import com.amazon.aws.trayapp.config.WorkerProperties;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Pattern;

import static com.amazon.aws.trayapp.source.query.validation.SqlIdentifierUtils.quote;
import static com.amazon.aws.trayapp.source.query.validation.SqlIdentifierUtils.unquote;

/**
 * Converts a validated user SELECT query into the two SQL statements used by
 * distributed execution: per-chunk worker SQL and final combine SQL.
 */
@Service
public class QueryPlannerService {

    private static final Logger log = LoggerFactory.getLogger(QueryPlannerService.class);

    private static final Pattern USES_TABLE_NAME =
            Pattern.compile("\\bdata\"?\\.", Pattern.CASE_INSENSITIVE);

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
        Set<String> fileColumns = caseInsensitiveSet();
        request.schema().columns().forEach(column -> fileColumns.add(column.name()));

        PlanningResult result = isGrouped(originalQuery)
                ? planGroupedQuery(originalQuery, fileColumns)
                : planSimpleSelect(originalQuery, fileColumns);

        log.info("Query planning completed successfully");
        log.debug("Per-chunk SQL: {}", result.perChunkSql());
        log.debug("Combine SQL: {}", result.combineSql());

        return result;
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

    private boolean isGrouped(PlainSelect query) {
        return query.getGroupBy() != null || query.getSelectItems().stream()
                .anyMatch(item -> ExpressionReferences.isAggregate(item.getExpression()));
    }

    /** Workers do everything except the final sort, so combining only puts the rows together. */
    private PlanningResult planSimpleSelect(PlainSelect original, Set<String> fileColumns)
            throws NonParallelizableException {
        PlainSelect perChunk = new PlainSelect();
        perChunk.setSelectItems(original.getSelectItems());
        perChunk.setFromItem(tableLike(original, "input_table"));
        perChunk.setWhere(original.getWhere());
        if (workerPresortingEnabled) {
            perChunk.setOrderByElements(original.getOrderByElements());
        }

        PlainSelect combine = new PlainSelect();
        combine.addSelectItem(new AllColumns());
        combine.setFromItem(tableLike(original, "partial_results"));
        boolean selectsEveryColumn = original.getSelectItems().stream()
                .anyMatch(item -> ExpressionReferences.of(item.getExpression()).hasStar());
        combine.setOrderByElements(selectsEveryColumn
                ? original.getOrderByElements()
                : orderByForCombine(original, sortableOutputColumns(original, fileColumns)));

        return new PlanningResult(perChunk.toString(), combine.toString());
    }

    /**
     * Workers return the group columns and one partial value per aggregate. The
     * combine query has the select items of the original query in their original
     * order, with every aggregate replaced by one that merges the partial values.
     */
    private PlanningResult planGroupedQuery(PlainSelect original, Set<String> fileColumns)
            throws NonParallelizableException {
        if (!ExpressionReferences.of(original.getWhere()).usesOnly(fileColumns)) {
            throw new NonParallelizableException("WHERE can only use columns of the file in a grouped query");
        }

        List<SelectItem<?>> partialItems = new ArrayList<>();
        Set<String> groupColumns = caseInsensitiveSet();
        for (Column column : groupByColumns(original)) {
            String name = unquote(column.getColumnName());
            if (!fileColumns.contains(name)) {
                throw new NonParallelizableException(
                        "GROUP BY can only use columns of the file, and '" + name + "' is not one");
            }
            if (groupColumns.add(name)) {
                partialItems.add(new SelectItem<>(column));
            }
        }

        Set<String> partialNames = caseInsensitiveSet();
        partialNames.addAll(groupColumns);
        List<SelectItem<?>> combineItems = new ArrayList<>();
        for (SelectItem<?> item : original.getSelectItems()) {
            if (ExpressionReferences.isAggregate(item.getExpression())) {
                Function function = (Function) item.getExpression();
                String outputName = aggregateOutputName(item, function);
                String partialName = reservePartialName(outputName, partialNames);
                partialItems.addAll(aggregationRewriter.rewriteForPerChunk(function, partialName));
                SelectItem<?> combineItem = aggregationRewriter.rewriteForCombine(function, partialName);
                combineItem.setAlias(new Alias(quote(outputName), true));
                combineItems.add(combineItem);
            } else if (ExpressionReferences.of(item.getExpression()).usesOnly(groupColumns)) {
                combineItems.add(item);
            } else {
                throw new NonParallelizableException("'" + item.getExpression()
                        + "' has to be an aggregate or use only GROUP BY columns");
            }
        }

        PlainSelect perChunk = new PlainSelect();
        perChunk.setSelectItems(partialItems);
        perChunk.setFromItem(tableLike(original, "input_table"));
        perChunk.setWhere(original.getWhere());
        perChunk.setGroupByElement(original.getGroupBy());
        if (workerPresortingEnabled) {
            perChunk.setOrderByElements(leadingGroupColumns(original.getOrderByElements(), groupColumns));
        }

        PlainSelect combine = new PlainSelect();
        combine.setDistinct(original.getDistinct());
        combine.setSelectItems(combineItems);
        combine.setFromItem(tableLike(original, "partial_results"));
        combine.setGroupByElement(original.getGroupBy());
        combine.setOrderByElements(orderByForCombine(original, groupColumns));

        return new PlanningResult(perChunk.toString(), combine.toString());
    }

    /** Keeps the name the query uses for its table, so {@code d.column} and {@code data.column} still work. */
    private Table tableLike(PlainSelect original, String name) {
        Alias alias = original.getFromItem().getAlias();
        if (alias == null && USES_TABLE_NAME.matcher(original.toString()).find()) {
            alias = new Alias("data", true);
        }
        return new Table(name).withAlias(alias);
    }

    private List<Column> groupByColumns(PlainSelect query) {
        List<Column> columns = new ArrayList<>();
        if (query.getGroupBy() != null) {
            for (Object expression : query.getGroupBy().getGroupByExpressionList()) {
                columns.add((Column) expression);
            }
        }
        return columns;
    }

    /**
     * Output columns that mean the same thing when they are used inside an
     * ORDER BY expression. A file column that was selected under another name, or
     * whose name was given to something else, is left out.
     */
    private Set<String> sortableOutputColumns(PlainSelect query, Set<String> fileColumns) {
        Set<String> sortable = caseInsensitiveSet();
        for (SelectItem<?> item : query.getSelectItems()) {
            String name = outputName(item);
            boolean isThatColumn = item.getExpression() instanceof Column column
                    && unquote(column.getColumnName()).equalsIgnoreCase(name);
            if (name != null && (isThatColumn || !fileColumns.contains(name))) {
                sortable.add(name);
            }
        }
        return sortable;
    }

    /**
     * Rewrites ORDER BY for the combine query, which sees the partial results
     * and not the file. Sorting by a select item becomes sorting by its position.
     */
    private List<OrderByElement> orderByForCombine(PlainSelect original, Set<String> availableColumns)
            throws NonParallelizableException {
        if (original.getOrderByElements() == null) {
            return null;
        }
        List<OrderByElement> elements = new ArrayList<>();
        for (OrderByElement element : original.getOrderByElements()) {
            OrderByElement combined = new OrderByElement();
            combined.setExpression(sortKeyForCombine(element.getExpression(), original, availableColumns));
            combined.setAsc(element.isAsc());
            combined.setAscDescPresent(element.isAscDescPresent());
            combined.setNullOrdering(element.getNullOrdering());
            elements.add(combined);
        }
        return elements;
    }

    private Expression sortKeyForCombine(Expression key, PlainSelect original, Set<String> availableColumns)
            throws NonParallelizableException {
        List<SelectItem<?>> items = original.getSelectItems();
        if (key instanceof LongValue) {
            return key;
        }
        if (key instanceof Column column && column.getTable() == null) {
            String name = unquote(column.getColumnName());
            if (items.stream().anyMatch(item -> name.equalsIgnoreCase(outputName(item)))) {
                return key;
            }
        }
        for (int i = 0; i < items.size(); i++) {
            if (isSameExpression(key, items.get(i).getExpression())) {
                return new LongValue(i + 1);
            }
        }
        if (ExpressionReferences.of(key).usesOnly(availableColumns)) {
            return key;
        }
        throw new NonParallelizableException("ORDER BY " + key
                + " is not supported in distributed mode unless it is also in SELECT");
    }

    /** Ignores case and quoting, except when there is a string literal where they matter. */
    private boolean isSameExpression(Expression left, Expression right) {
        String a = left.toString();
        String b = right.toString();
        return a.equals(b) || (!a.contains("'") && a.replace("\"", "").equalsIgnoreCase(b.replace("\"", "")));
    }

    /** Workers can only sort by group columns, because they do not know the final aggregates. */
    private List<OrderByElement> leadingGroupColumns(List<OrderByElement> elements, Set<String> groupColumns) {
        if (elements == null) {
            return null;
        }
        List<OrderByElement> leading = elements.stream()
                .takeWhile(element -> element.getExpression() instanceof Column column
                        && groupColumns.contains(unquote(column.getColumnName())))
                .toList();
        return leading.isEmpty() ? null : leading;
    }

    private String outputName(SelectItem<?> item) {
        if (item.getAlias() != null) {
            return unquote(item.getAlias().getName());
        }
        return item.getExpression() instanceof Column column ? unquote(column.getColumnName()) : null;
    }

    private String aggregateOutputName(SelectItem<?> item, Function function) {
        if (item.getAlias() != null) {
            return unquote(item.getAlias().getName());
        }
        String functionName = function.getName().toLowerCase(Locale.ROOT);
        if (function.getParameters() != null && !function.getParameters().isEmpty()
                && function.getParameters().get(0) instanceof Column column) {
            return functionName + "_" + unquote(column.getColumnName());
        }
        return functionName;
    }

    /** AVG needs two partial columns, so the names derived from this one are reserved as well. */
    private String reservePartialName(String wanted, Set<String> taken) {
        String name = wanted;
        for (int i = 2; taken.contains(name) || taken.contains(name + "_sum") || taken.contains(name + "_count"); i++) {
            name = wanted + "_" + i;
        }
        taken.addAll(List.of(name, name + "_sum", name + "_count"));
        return name;
    }

    private static Set<String> caseInsensitiveSet() {
        return new TreeSet<>(String.CASE_INSENSITIVE_ORDER);
    }
}
