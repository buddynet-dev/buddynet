package com.amazon.aws.tray_app.source.query;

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
 * Property-based tests for concat column validation in QueryValidatorService.
 *
 * Feature: concat-column-step
 * - Property 3: Missing column is rejected
 * - Property 4: Non-string column is rejected
 * - Property 5: Output name conflict is rejected
 *
 * Validates: Requirements 2.1, 2.2, 2.3
 */
class ConcatColumnValidationPropertyTest {

    private final QueryValidatorService validator = new QueryValidatorService();

    private static final Set<String> STRING_TYPES = Set.of("VARCHAR", "TEXT", "CHAR", "BLOB");

    private static final Set<String> NON_STRING_TYPES = Set.of(
            "INTEGER", "BIGINT", "DOUBLE", "FLOAT", "BOOLEAN", "DATE", "TIMESTAMP"
    );

    // ========== Property 3: Missing column is rejected ==========

    @Property(tries = 100)
    @Label("Feature: concat-column-step, Property 3: Missing column is rejected")
    void missingColumnIsRejected(
            @ForAll("stringSchema") CsvSchema schema,
            @ForAll("missingColumnName") String missingColumn) {

        // Ensure the missing column is not in the schema
        Assume.that(!schema.hasColumn(missingColumn));
        Assume.that(schema.columns().size() >= 1);

        String existingColumn = schema.columns().get(0).name();

        // Build CONCAT_WS SQL with one valid column and one missing column
        String sql = String.format(
                "SELECT *, CONCAT_WS(' ', \"%s\", \"%s\") AS \"concat_result\" FROM data",
                existingColumn, missingColumn);

        assertThatThrownBy(() -> validator.validate(sql, schema))
                .isInstanceOf(SchemaValidationException.class)
                .hasMessageContaining(missingColumn);
    }

    @Property(tries = 100)
    @Label("Feature: concat-column-step, Property 3b: All missing columns are rejected")
    void allMissingColumnsAreRejected(
            @ForAll("stringSchema") CsvSchema schema,
            @ForAll("missingColumnName") String missingCol1,
            @ForAll("missingColumnName") String missingCol2) {

        Assume.that(!schema.hasColumn(missingCol1));
        Assume.that(!schema.hasColumn(missingCol2));
        Assume.that(!missingCol1.equals(missingCol2));

        String sql = String.format(
                "SELECT *, CONCAT_WS(' ', \"%s\", \"%s\") AS \"concat_result\" FROM data",
                missingCol1, missingCol2);

        assertThatThrownBy(() -> validator.validate(sql, schema))
                .isInstanceOf(SchemaValidationException.class)
                .hasMessageContaining("missing column");
    }

    // ========== Property 4: Non-string column is rejected ==========

    @Property(tries = 100)
    @Label("Feature: concat-column-step, Property 4: Non-string column is rejected")
    void nonStringColumnIsRejected(
            @ForAll("schemaWithNonStringColumn") CsvSchema schema) {

        // Find the non-string column and a string column
        String nonStringCol = null;
        String stringCol = null;
        for (ColumnDefinition col : schema.columns()) {
            if (NON_STRING_TYPES.contains(col.type().toUpperCase())) {
                nonStringCol = col.name();
            } else if (STRING_TYPES.contains(col.type().toUpperCase())) {
                stringCol = col.name();
            }
        }
        Assume.that(nonStringCol != null && stringCol != null);

        // Reference non-string column in CONCAT_WS
        String sql = String.format(
                "SELECT *, CONCAT_WS(' ', \"%s\", \"%s\") AS \"concat_result\" FROM data",
                stringCol, nonStringCol);

        assertThatThrownBy(() -> validator.validate(sql, schema))
                .isInstanceOf(SchemaValidationException.class)
                .hasMessageContaining("non-string");
    }

    @Property(tries = 100)
    @Label("Feature: concat-column-step, Property 4b: Non-string column as first arg is rejected")
    void nonStringFirstColumnIsRejected(
            @ForAll("schemaWithNonStringColumn") CsvSchema schema) {

        String nonStringCol = null;
        String stringCol = null;
        for (ColumnDefinition col : schema.columns()) {
            if (NON_STRING_TYPES.contains(col.type().toUpperCase())) {
                nonStringCol = col.name();
            } else if (STRING_TYPES.contains(col.type().toUpperCase())) {
                stringCol = col.name();
            }
        }
        Assume.that(nonStringCol != null && stringCol != null);

        // Non-string column as the first column argument
        String sql = String.format(
                "SELECT *, CONCAT_WS(' ', \"%s\", \"%s\") AS \"concat_result\" FROM data",
                nonStringCol, stringCol);

        assertThatThrownBy(() -> validator.validate(sql, schema))
                .isInstanceOf(SchemaValidationException.class)
                .hasMessageContaining("non-string");
    }

    // ========== Property 5: Output name conflict is rejected ==========

    @Property(tries = 100)
    @Label("Feature: concat-column-step, Property 5: Output name conflict is rejected")
    void outputNameConflictIsRejected(
            @ForAll("stringSchemaWithMultipleColumns") CsvSchema schema) {

        String col1 = schema.columns().get(0).name();
        String col2 = schema.columns().get(1).name();
        // Use the first column name as the output alias — this conflicts
        String conflictingAlias = schema.columns().get(0).name();

        String sql = String.format(
                "SELECT *, CONCAT_WS(' ', \"%s\", \"%s\") AS \"%s\" FROM data",
                col1, col2, conflictingAlias);

        assertThatThrownBy(() -> validator.validate(sql, schema))
                .isInstanceOf(SchemaValidationException.class)
                .hasMessageContaining("conflicts");
    }

    @Property(tries = 100)
    @Label("Feature: concat-column-step, Property 5b: Output name conflict is case-insensitive")
    void outputNameConflictIsCaseInsensitive(
            @ForAll("stringSchemaWithMultipleColumns") CsvSchema schema) {

        String col1 = schema.columns().get(0).name();
        String col2 = schema.columns().get(1).name();
        // Use uppercase version of existing column name as alias
        String conflictingAlias = schema.columns().get(0).name().toUpperCase();

        String sql = String.format(
                "SELECT *, CONCAT_WS(' ', \"%s\", \"%s\") AS \"%s\" FROM data",
                col1, col2, conflictingAlias);

        assertThatThrownBy(() -> validator.validate(sql, schema))
                .isInstanceOf(SchemaValidationException.class)
                .hasMessageContaining("conflicts");
    }

    // ========== Providers ==========

    @Provide
    Arbitrary<CsvSchema> stringSchema() {
        return Arbitraries.integers().between(2, 5).flatMap(numColumns -> {
            Arbitrary<String> stringType = Arbitraries.of(STRING_TYPES.toArray(new String[0]));
            return stringType.list().ofSize(numColumns).map(types -> {
                List<ColumnDefinition> columns = new ArrayList<>();
                for (int i = 0; i < numColumns; i++) {
                    columns.add(new ColumnDefinition("strcol" + i, types.get(i)));
                }
                return new CsvSchema(columns);
            });
        });
    }

    @Provide
    Arbitrary<CsvSchema> stringSchemaWithMultipleColumns() {
        return Arbitraries.integers().between(2, 5).flatMap(numColumns -> {
            Arbitrary<String> stringType = Arbitraries.of(STRING_TYPES.toArray(new String[0]));
            return stringType.list().ofSize(numColumns).map(types -> {
                List<ColumnDefinition> columns = new ArrayList<>();
                for (int i = 0; i < numColumns; i++) {
                    columns.add(new ColumnDefinition("strcol" + i, types.get(i)));
                }
                return new CsvSchema(columns);
            });
        });
    }

    @Provide
    Arbitrary<CsvSchema> schemaWithNonStringColumn() {
        return Arbitraries.integers().between(2, 5).flatMap(numColumns -> {
            Arbitrary<String> stringType = Arbitraries.of(STRING_TYPES.toArray(new String[0]));
            Arbitrary<String> nonStringType = Arbitraries.of(NON_STRING_TYPES.toArray(new String[0]));
            return stringType.list().ofSize(numColumns - 1).flatMap(stringTypes -> {
                return nonStringType.map(nonStrType -> {
                    List<ColumnDefinition> columns = new ArrayList<>();
                    // First column is non-string
                    columns.add(new ColumnDefinition("numcol", nonStrType));
                    // Rest are string
                    for (int i = 0; i < numColumns - 1; i++) {
                        columns.add(new ColumnDefinition("strcol" + i, stringTypes.get(i)));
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
}
