package com.amazon.aws.tray_app.source.query;

import com.amazon.aws.tray_app.source.query.dto.ResultTransportFormat;
import com.amazon.aws.tray_app.source.schema.CsvSchema;
import net.sf.jsqlparser.JSQLParserException;
import net.sf.jsqlparser.expression.Expression;
import net.sf.jsqlparser.parser.CCJSqlParserUtil;
import net.sf.jsqlparser.statement.Statement;
import net.sf.jsqlparser.statement.select.AllColumns;
import net.sf.jsqlparser.statement.select.PlainSelect;
import net.sf.jsqlparser.statement.select.Select;
import net.sf.jsqlparser.statement.select.SelectItem;
import com.amazon.aws.tray_app.config.QueryResultProperties;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import java.nio.file.Path;
import java.util.Locale;
import java.util.regex.Pattern;

/**
 * Chooses the partial result transport before tasks are assigned.
 */
@Service
public class ResultTransportStrategyService {

    private static final Logger log = LoggerFactory.getLogger(ResultTransportStrategyService.class);

    private static final Pattern AGGREGATE_FUNCTION = Pattern.compile(
            "(?i).*\\b(COUNT|SUM|AVG|MIN|MAX)\\s*\\(.*");

    private final GroupCardinalityEstimator groupCardinalityEstimator;
    private final ResultTransportFormat forcedFormat;
    private final int sampleRows;
    private final double uniqueRatioThreshold;
    private final int minSampleRows;
    private final ResultTransportFormat uncertainFormat;

    @Autowired
    public ResultTransportStrategyService(GroupCardinalityEstimator groupCardinalityEstimator,
                                          QueryResultProperties queryResultProperties) {
        this(groupCardinalityEstimator,
                queryResultProperties.getTransport(),
                queryResultProperties.getGroupCardinalitySampleRows(),
                queryResultProperties.getGroupCardinalityUniqueRatioThreshold(),
                queryResultProperties.getGroupCardinalityMinSampleRows(),
                queryResultProperties.getGroupCardinalityUncertainFormat());
    }

    ResultTransportStrategyService(
            GroupCardinalityEstimator groupCardinalityEstimator,
            String configuredTransport,
            int sampleRows,
            double uniqueRatioThreshold,
            int minSampleRows,
            String uncertainFormat) {
        if (sampleRows <= 0) {
            throw new IllegalArgumentException("sampleRows must be positive");
        }
        if (uniqueRatioThreshold < 0 || uniqueRatioThreshold > 1) {
            throw new IllegalArgumentException("uniqueRatioThreshold must be between 0 and 1");
        }
        if (minSampleRows < 0) {
            throw new IllegalArgumentException("minSampleRows must not be negative");
        }
        this.groupCardinalityEstimator = groupCardinalityEstimator;
        this.forcedFormat = parseConfiguredTransport(configuredTransport);
        this.sampleRows = sampleRows;
        this.uniqueRatioThreshold = uniqueRatioThreshold;
        this.minSampleRows = minSampleRows;
        this.uncertainFormat = parseResultFormat(uncertainFormat);
    }

    public ResultTransportFormat choose(String sql,
                                        Path sourceFile,
                                        CsvSchema schema) {
        long totalStart = System.nanoTime();
        if (forcedFormat != null) {
            return logDecision(
                    sql,
                    forcedFormat,
                    "forced-config",
                    totalStart,
                    0,
                    0,
                    null);
        }

        long parseStart = System.nanoTime();
        PlainSelect query = parseSelect(sql);
        long parseNanos = System.nanoTime() - parseStart;
        if (query == null) {
            return logDecision(
                    sql,
                    uncertainFormat,
                    "parse-uncertain",
                    totalStart,
                    parseNanos,
                    0,
                    null);
        }

        if (query.getGroupBy() == null) {
            boolean pureAggregate = allSelectItemsAreAggregates(query);
            ResultTransportFormat format = pureAggregate
                    ? ResultTransportFormat.QUERY_RESULT_JSON
                    : ResultTransportFormat.ARROW_IPC_STREAM;
            return logDecision(
                    sql,
                    format,
                    pureAggregate
                            ? "aggregate-without-group-by"
                            : "detail-select-without-group-by",
                    totalStart,
                    parseNanos,
                    0,
                    null);
        }

        long estimateStart = System.nanoTime();
        GroupCardinalityEstimate estimate = groupCardinalityEstimator.estimate(
                sourceFile,
                schema,
                query,
                sampleRows);
        long estimateNanos = System.nanoTime() - estimateStart;
        if (estimate.uncertain()) {
            return logDecision(
                    sql,
                    uncertainFormat,
                    "group-cardinality-uncertain",
                    totalStart,
                    parseNanos,
                    estimateNanos,
                    estimate);
        }
        if (estimate.sampleRows() < minSampleRows) {
            return logDecision(
                    sql,
                    ResultTransportFormat.QUERY_RESULT_JSON,
                    "group-cardinality-small-sample",
                    totalStart,
                    parseNanos,
                    estimateNanos,
                    estimate);
        }
        ResultTransportFormat format = estimate.uniqueRatio() >= uniqueRatioThreshold
                ? ResultTransportFormat.ARROW_IPC_STREAM
                : ResultTransportFormat.QUERY_RESULT_JSON;
        return logDecision(
                sql,
                format,
                "group-cardinality-ratio",
                totalStart,
                parseNanos,
                estimateNanos,
                estimate);
    }

    private ResultTransportFormat logDecision(String sql,
                                              ResultTransportFormat format,
                                              String reason,
                                              long totalStart,
                                              long parseNanos,
                                              long cardinalityNanos,
                                              GroupCardinalityEstimate estimate) {
        long totalNanos = System.nanoTime() - totalStart;
        if (estimate == null) {
            log.info("[query-transport] format={} reason={} total={}ms parse={}ms cardinality={}ms sql=\"{}\"",
                    format,
                    reason,
                    millis(totalNanos),
                    millis(parseNanos),
                    millis(cardinalityNanos),
                    sqlSummary(sql));
        } else {
            log.info("[query-transport] format={} reason={} total={}ms parse={}ms cardinality={}ms sampleRows={} sampleGroups={} uniqueRatio={} threshold={} minSampleRows={} sql=\"{}\"",
                    format,
                    reason,
                    millis(totalNanos),
                    millis(parseNanos),
                    millis(cardinalityNanos),
                    estimate.sampleRows(),
                    estimate.sampleGroups(),
                    String.format(Locale.ROOT, "%.4f", estimate.uniqueRatio()),
                    uniqueRatioThreshold,
                    minSampleRows,
                    sqlSummary(sql));
        }
        return format;
    }

    private long millis(long nanos) {
        return nanos / 1_000_000;
    }

    private String sqlSummary(String sql) {
        if (sql == null) {
            return "";
        }
        String summary = sql.replaceAll("\\s+", " ").trim();
        return summary.length() <= 120
                ? summary
                : summary.substring(0, 117) + "...";
    }

    private PlainSelect parseSelect(String sql) {
        try {
            Statement statement = CCJSqlParserUtil.parse(sql);
            if (statement instanceof Select select) {
                return select.getPlainSelect();
            }
            return null;
        } catch (JSQLParserException | RuntimeException e) {
            return null;
        }
    }

    private boolean allSelectItemsAreAggregates(PlainSelect query) {
        if (query.getSelectItems() == null || query.getSelectItems().isEmpty()) {
            return false;
        }
        for (SelectItem<?> item : query.getSelectItems()) {
            Expression expression = item.getExpression();
            if (expression == null
                    || expression instanceof AllColumns
                    || !containsAggregate(expression)) {
                return false;
            }
        }
        return true;
    }

    private boolean containsAggregate(Expression expression) {
        return AGGREGATE_FUNCTION.matcher(expression.toString()).matches();
    }

    private ResultTransportFormat parseConfiguredTransport(String value) {
        String normalized = normalizeFormat(value);
        if (normalized.isEmpty() || "auto".equals(normalized)) {
            return null;
        }
        return parseNormalizedFormat(normalized);
    }

    private ResultTransportFormat parseResultFormat(String value) {
        return parseNormalizedFormat(normalizeFormat(value));
    }

    private ResultTransportFormat parseNormalizedFormat(String value) {
        return switch (value) {
            case "json", "query_result", "query_result_json" ->
                    ResultTransportFormat.QUERY_RESULT_JSON;
            case "arrow", "arrow_ipc", "arrow_ipc_stream" ->
                    ResultTransportFormat.ARROW_IPC_STREAM;
            default -> throw new IllegalArgumentException(
                    "Unsupported result transport format: " + value);
        };
    }

    private String normalizeFormat(String value) {
        if (value == null) {
            return "";
        }
        return value.trim()
                .toLowerCase(Locale.ROOT)
                .replace("-", "_");
    }
}
