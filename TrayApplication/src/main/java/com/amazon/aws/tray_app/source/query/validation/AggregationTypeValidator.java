package com.amazon.aws.tray_app.source.query.validation;

import com.amazon.aws.tray_app.source.query.exception.InvalidSqlException;
import com.amazon.aws.tray_app.source.schema.ColumnDefinition;
import com.amazon.aws.tray_app.source.schema.CsvSchema;
import net.sf.jsqlparser.expression.Expression;
import net.sf.jsqlparser.expression.Function;
import net.sf.jsqlparser.schema.Column;
import net.sf.jsqlparser.statement.select.PlainSelect;
import net.sf.jsqlparser.statement.select.Select;
import net.sf.jsqlparser.statement.select.SelectItem;

import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * Checks aggregate functions against the CSV schema before planning. For
 * example, numeric aggregates such as AVG and SUM cannot run on VARCHAR data.
 */
class AggregationTypeValidator {

    private static final Set<String> NUMERIC_AGGREGATES = Set.of("AVG", "SUM", "MIN", "MAX");
    private static final Set<String> NUMERIC_TYPES = Set.of(
            "TINYINT", "SMALLINT", "INTEGER", "BIGINT", "HUGEINT",
            "UTINYINT", "USMALLINT", "UINTEGER", "UBIGINT",
            "FLOAT", "REAL", "DOUBLE"
    );

    void validate(Select select, CsvSchema schema) throws InvalidSqlException {
        PlainSelect plainSelect = select.getPlainSelect();
        if (plainSelect == null) return;

        Map<String, ColumnDefinition> columnsByName = schema.columns().stream()
                .collect(Collectors.toMap(
                        column -> column.name().toLowerCase(Locale.ROOT),
                        column -> column,
                        (existing, ignored) -> existing
                ));

        for (SelectItem<?> item : plainSelect.getSelectItems()) {
            validate(item.getExpression(), columnsByName);
        }
    }

    private void validate(Expression expression, Map<String, ColumnDefinition> columnsByName)
            throws InvalidSqlException {
        if (expression == null) return;

        if (expression instanceof Function function) {
            String functionName = normalizeFunctionName(function);

            if (requiresNumericColumn(functionName)) {
                validateNumericAggregate(function, functionName, columnsByName);
            }

            if (function.getParameters() != null && function.getParameters().getExpressions() != null) {
                for (Expression parameter : function.getParameters().getExpressions()) {
                    validate(parameter, columnsByName);
                }
            }
        }
    }

    private void validateNumericAggregate(
            Function function,
            String functionName,
            Map<String, ColumnDefinition> columnsByName) throws InvalidSqlException {

        if (function.isAllColumns() || function.getParameters() == null || function.getParameters().isEmpty()) {
            return;
        }

        Object firstParameter = function.getParameters().get(0);
        if (!(firstParameter instanceof Column column)) {
            return;
        }

        String columnName = SqlIdentifierUtils.normalizeColumnName(column.getColumnName());
        ColumnDefinition columnDefinition = columnsByName.get(columnName.toLowerCase(Locale.ROOT));
        if (columnDefinition == null || isNumericType(columnDefinition.type())) {
            return;
        }

        throw new InvalidSqlException(String.format(
                "%s is not supported for column '%s' because it is %s. Choose a numeric column.",
                aggregationDisplayName(functionName),
                columnDefinition.name(),
                columnDefinition.type()));
    }

    private String normalizeFunctionName(Function function) {
        return function.getName() == null ? "" : function.getName().toUpperCase(Locale.ROOT);
    }

    private boolean requiresNumericColumn(String functionName) {
        return NUMERIC_AGGREGATES.contains(functionName);
    }

    private boolean isNumericType(String type) {
        String normalizedType = type.toUpperCase(Locale.ROOT);
        return normalizedType.startsWith("DECIMAL")
                || normalizedType.startsWith("NUMERIC")
                || NUMERIC_TYPES.contains(normalizedType);
    }

    private String aggregationDisplayName(String functionName) {
        return switch (functionName) {
            case "AVG" -> "Average";
            case "SUM" -> "Sum";
            case "MIN" -> "Min";
            case "MAX" -> "Max";
            default -> functionName;
        };
    }

}
