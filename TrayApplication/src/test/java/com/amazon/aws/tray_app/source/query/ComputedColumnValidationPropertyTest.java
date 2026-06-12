package com.amazon.aws.tray_app.source.query;

import com.amazon.aws.tray_app.source.query.exception.InvalidSqlException;
import com.amazon.aws.tray_app.source.query.validation.QueryValidatorService;
import com.amazon.aws.tray_app.source.schema.ColumnDefinition;
import com.amazon.aws.tray_app.source.schema.CsvSchema;
import com.amazon.aws.tray_app.source.schema.SchemaValidationException;
import net.jqwik.api.*;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.*;

/**
 * Property-based tests for computed column validation in QueryValidatorService.
 *
 * Feature: computed-column-step
 * - Property 3: Missing column is rejected
 * - Property 4: Non-numeric column is rejected
 * - Property 5: Output name conflict is rejected
 *
 * Validates: Requirements 2.1, 2.2, 2.3
 */
class ComputedColumnValidationPropertyTest {

    private final QueryValidatorService validator = new QueryValidatorService();

    private static final Set<String> NUMERIC_TYPES = Set.of(
            "TINYINT", "SMALLINT", "INTEGER", "BIGINT", "HUGEINT",
            "FLOAT", "REAL", "DOUBLE"
    );

    private static final Set<String> NON_NUMERIC_TYPES = Set.of(
            "VARCHAR", "TEXT", "BOOLEAN", "DATE", "TIMESTAMP"
    );

    private static final String[] OPERATORS = {"+", "-", "*", "/"};

    // ========== Property 3: Missing column is rejected ==========

    @Property(tries = 100)
    @Label("Feature: computed-column-step, Property 3: Missing column is rejected")
    void missingColumnIsRejected(
            @ForAll("numericSchema") CsvSchema schema,
            @ForAll("missingColumnName") String missingColumn,
            @ForAll("operator") String operator) {

        // Ensure the missing column is not in the schema
        Assume.that(!schema.hasColumn(missingColumn));

        String existingColumn = schema.columns().get(0).name();

        // Test missing column on the left side
        String sqlLeft = String.format("SELECT *, %s %s %s AS computed FROM data",
                missingColumn, operator, existingColumn);

        assertThatThrownBy(() -> validator.validate(sqlLeft, schema))
                .isInstanceOf(SchemaValidationException.class)
                .hasMessageContaining(missingColumn);
    }

    @Property(tries = 100)
    @Label("Feature: computed-column-step, Property 3b: Missing right column is rejected")
    void missingRightColumnIsRejected(
            @ForAll("numericSchema") CsvSchema schema,
            @ForAll("missingColumnName") String missingColumn,
            @ForAll("nonDivisionOperator") String operator) {

        Assume.that(!schema.hasColumn(missingColumn));

        String existingColumn = schema.columns().get(0).name();

        // Test missing column on the right side (non-division operators only,
        // since division uses NULLIF which wraps the column in a function)
        String sql = String.format("SELECT *, %s %s %s AS computed FROM data",
                existingColumn, operator, missingColumn);

        assertThatThrownBy(() -> validator.validate(sql, schema))
                .isInstanceOf(SchemaValidationException.class)
                .hasMessageContaining(missingColumn);
    }

    // ========== Property 4: Non-numeric column is rejected ==========

    @Property(tries = 100)
    @Label("Feature: computed-column-step, Property 4: Non-numeric column is rejected")
    void nonNumericColumnIsRejected(
            @ForAll("schemaWithNonNumericColumn") CsvSchema schema,
            @ForAll("operator") String operator) {

        // Find the non-numeric column and a numeric column
        String nonNumericCol = null;
        String numericCol = null;
        for (ColumnDefinition col : schema.columns()) {
            if (NON_NUMERIC_TYPES.contains(col.type().toUpperCase())) {
                nonNumericCol = col.name();
            } else if (NUMERIC_TYPES.contains(col.type().toUpperCase())) {
                numericCol = col.name();
            }
        }
        Assume.that(nonNumericCol != null && numericCol != null);

        // Reference non-numeric column in arithmetic
        String sql = String.format("SELECT *, %s %s %s AS computed FROM data",
                nonNumericCol, operator, numericCol);

        assertThatThrownBy(() -> validator.validate(sql, schema))
                .isInstanceOf(SchemaValidationException.class)
                .hasMessageContaining("non-numeric");
    }

    @Property(tries = 100)
    @Label("Feature: computed-column-step, Property 4b: Non-numeric right column is rejected")
    void nonNumericRightColumnIsRejected(
            @ForAll("schemaWithNonNumericColumn") CsvSchema schema,
            @ForAll("nonDivisionOperator") String operator) {

        String nonNumericCol = null;
        String numericCol = null;
        for (ColumnDefinition col : schema.columns()) {
            if (NON_NUMERIC_TYPES.contains(col.type().toUpperCase())) {
                nonNumericCol = col.name();
            } else if (NUMERIC_TYPES.contains(col.type().toUpperCase())) {
                numericCol = col.name();
            }
        }
        Assume.that(nonNumericCol != null && numericCol != null);

        // Non-numeric on the right side (non-division operators only,
        // since division uses NULLIF which wraps the column in a function)
        String sql = String.format("SELECT *, %s %s %s AS computed FROM data",
                numericCol, operator, nonNumericCol);

        assertThatThrownBy(() -> validator.validate(sql, schema))
                .isInstanceOf(SchemaValidationException.class)
                .hasMessageContaining("non-numeric");
    }

    // ========== Property 5: Output name conflict is rejected ==========

    @Property(tries = 100)
    @Label("Feature: computed-column-step, Property 5: Output name conflict is rejected")
    void outputNameConflictIsRejected(
            @ForAll("numericSchemaWithMultipleColumns") CsvSchema schema,
            @ForAll("operator") String operator) {

        // Use the first column as the output alias (conflicts with existing schema)
        String leftCol = schema.columns().get(0).name();
        String rightCol = schema.columns().get(1).name();
        String conflictingAlias = schema.columns().get(0).name();

        String sql = String.format("SELECT *, %s %s %s AS %s FROM data",
                leftCol, operator, rightCol, conflictingAlias);

        assertThatThrownBy(() -> validator.validate(sql, schema))
                .isInstanceOf(SchemaValidationException.class)
                .hasMessageContaining("conflicts");
    }

    @Property(tries = 100)
    @Label("Feature: computed-column-step, Property 5b: Output name conflict is case-insensitive")
    void outputNameConflictIsCaseInsensitive(
            @ForAll("numericSchemaWithMultipleColumns") CsvSchema schema,
            @ForAll("operator") String operator) {

        String leftCol = schema.columns().get(0).name();
        String rightCol = schema.columns().get(1).name();
        // Use uppercase version of existing column name as alias
        String conflictingAlias = schema.columns().get(0).name().toUpperCase();

        String sql = String.format("SELECT *, %s %s %s AS %s FROM data",
                leftCol, operator, rightCol, conflictingAlias);

        assertThatThrownBy(() -> validator.validate(sql, schema))
                .isInstanceOf(SchemaValidationException.class)
                .hasMessageContaining("conflicts");
    }

    // ========== Providers ==========

    @Provide
    Arbitrary<CsvSchema> numericSchema() {
        return Arbitraries.integers().between(1, 5).flatMap(numColumns -> {
            Arbitrary<String> numericType = Arbitraries.of(NUMERIC_TYPES.toArray(new String[0]));
            return numericType.list().ofSize(numColumns).map(types -> {
                List<ColumnDefinition> columns = new ArrayList<>();
                for (int i = 0; i < numColumns; i++) {
                    columns.add(new ColumnDefinition("col" + i, types.get(i)));
                }
                return new CsvSchema(columns);
            });
        });
    }

    @Provide
    Arbitrary<CsvSchema> numericSchemaWithMultipleColumns() {
        return Arbitraries.integers().between(2, 5).flatMap(numColumns -> {
            Arbitrary<String> numericType = Arbitraries.of(NUMERIC_TYPES.toArray(new String[0]));
            return numericType.list().ofSize(numColumns).map(types -> {
                List<ColumnDefinition> columns = new ArrayList<>();
                for (int i = 0; i < numColumns; i++) {
                    columns.add(new ColumnDefinition("col" + i, types.get(i)));
                }
                return new CsvSchema(columns);
            });
        });
    }

    @Provide
    Arbitrary<CsvSchema> schemaWithNonNumericColumn() {
        return Arbitraries.integers().between(2, 5).flatMap(numColumns -> {
            Arbitrary<String> numericType = Arbitraries.of(NUMERIC_TYPES.toArray(new String[0]));
            Arbitrary<String> nonNumericType = Arbitraries.of(NON_NUMERIC_TYPES.toArray(new String[0]));
            return numericType.list().ofSize(numColumns - 1).flatMap(numericTypes -> {
                return nonNumericType.map(nonNumType -> {
                    List<ColumnDefinition> columns = new ArrayList<>();
                    // First column is non-numeric
                    columns.add(new ColumnDefinition("textcol", nonNumType));
                    // Rest are numeric
                    for (int i = 0; i < numColumns - 1; i++) {
                        columns.add(new ColumnDefinition("numcol" + i, numericTypes.get(i)));
                    }
                    return new CsvSchema(columns);
                });
            });
        });
    }

    @Provide
    Arbitrary<String> missingColumnName() {
        return Arbitraries.strings()
                .alpha()
                .ofMinLength(3)
                .ofMaxLength(10)
                .map(s -> "missing_" + s);
    }

    @Provide
    Arbitrary<String> operator() {
        return Arbitraries.of("+", "-", "*", "/");
    }

    @Provide
    Arbitrary<String> nonDivisionOperator() {
        return Arbitraries.of("+", "-", "*");
    }
}
