package com.amazon.aws.tray_app.source.query.validation;

import com.amazon.aws.tray_app.source.schema.ColumnDefinition;
import com.amazon.aws.tray_app.source.schema.CsvSchema;
import com.amazon.aws.tray_app.source.schema.SchemaValidationException;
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
 * Validates CONCAT_WS function calls in SELECT clauses. Checks that:
 * <ul>
 *   <li>Referenced columns exist in the schema</li>
 *   <li>Referenced columns are string types</li>
 *   <li>Output column aliases do not conflict with existing schema columns</li>
 * </ul>
 */
class ConcatColumnValidator {

    private static final Set<String> STRING_TYPES = Set.of("VARCHAR", "TEXT", "CHAR", "BLOB");

    void validate(Select select, CsvSchema schema) throws SchemaValidationException {
        PlainSelect plainSelect = select.getPlainSelect();
        if (plainSelect == null) return;

        Map<String, ColumnDefinition> columnsByName = new java.util.HashMap<>(schema.columns().stream()
                .collect(Collectors.toMap(
                        col -> col.name().toLowerCase(Locale.ROOT),
                        col -> col,
                        (existing, ignored) -> existing
                )));

        Set<String> schemaColumnNames = schema.columns().stream()
                .map(col -> col.name().toLowerCase(Locale.ROOT))
                .collect(Collectors.toSet());

        for (SelectItem<?> item : plainSelect.getSelectItems()) {
            Expression expr = item.getExpression();
            if (isConcatWsFunction(expr)) {
                validateConcatWsColumns((Function) expr, columnsByName);
                validateOutputColumnAlias(item, schemaColumnNames);

                // Register this concat column's alias so subsequent expressions can reference it.
                // DuckDB allows referencing earlier aliases in the same SELECT clause.
                if (item.getAlias() != null && item.getAlias().getName() != null) {
                    String alias = SqlIdentifierUtils.normalizeColumnName(item.getAlias().getName())
                            .toLowerCase(Locale.ROOT);
                    columnsByName.put(alias, new ColumnDefinition(item.getAlias().getName(), "VARCHAR"));
                }
            }
        }
    }

    private boolean isConcatWsFunction(Expression expr) {
        if (!(expr instanceof Function function)) return false;
        String name = function.getName();
        return name != null && "CONCAT_WS".equalsIgnoreCase(name);
    }

    private void validateConcatWsColumns(Function function, Map<String, ColumnDefinition> columnsByName)
            throws SchemaValidationException {
        if (function.getParameters() == null || function.getParameters().getExpressions() == null) return;

        var params = function.getParameters().getExpressions();
        // First parameter is the separator (a string literal), remaining are column references
        for (int i = 1; i < params.size(); i++) {
            Expression param = params.get(i);
            if (param instanceof Column column) {
                String columnName = SqlIdentifierUtils.normalizeColumnName(column.getColumnName());
                String normalizedName = columnName.toLowerCase(Locale.ROOT);

                ColumnDefinition colDef = columnsByName.get(normalizedName);
                if (colDef == null) {
                    throw new SchemaValidationException(
                            String.format("Concat column references missing column '%s'. Available columns: %s",
                                    columnName, columnsByName.keySet()));
                }

                if (!isStringType(colDef.type())) {
                    throw new SchemaValidationException(
                            String.format("Concat column references non-string column '%s' (type: %s). "
                                    + "Only string columns (VARCHAR, TEXT, CHAR, BLOB) can be used in concatenation.",
                                    colDef.name(), colDef.type()));
                }
            }
        }
    }

    private void validateOutputColumnAlias(SelectItem<?> item, Set<String> schemaColumnNames)
            throws SchemaValidationException {
        if (item.getAlias() == null) return;

        String aliasName = item.getAlias().getName();
        String normalizedAlias = SqlIdentifierUtils.normalizeColumnName(aliasName).toLowerCase(Locale.ROOT);

        if (schemaColumnNames.contains(normalizedAlias)) {
            throw new SchemaValidationException(
                    String.format("Concat column output name '%s' conflicts with an existing schema column. "
                            + "Choose a different output column name.", aliasName));
        }
    }

    private boolean isStringType(String type) {
        String normalizedType = type.toUpperCase(Locale.ROOT);
        return STRING_TYPES.contains(normalizedType);
    }
}
