package com.amazon.aws.tray_app.source.query;

import com.amazon.aws.tray_app.source.query.validation.QueryValidatorService;
import com.amazon.aws.tray_app.source.schema.ColumnDefinition;
import com.amazon.aws.tray_app.source.schema.CsvSchema;
import com.amazon.aws.tray_app.source.schema.SchemaValidationException;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.util.List;

import static org.assertj.core.api.Assertions.*;
import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;

/**
 * Unit tests for computed column validation in QueryValidatorService.
 * Hand-crafted schemas covering:
 * - Missing column (Requirement 2.1)
 * - Non-numeric (VARCHAR) column (Requirement 2.2)
 * - Conflicting output name (Requirement 2.3)
 */
class ComputedColumnValidationUnitTest {

    private final QueryValidatorService validator = new QueryValidatorService();

    private static final CsvSchema NUMERIC_SCHEMA = new CsvSchema(List.of(
            new ColumnDefinition("price", "DOUBLE"),
            new ColumnDefinition("quantity", "INTEGER"),
            new ColumnDefinition("discount", "FLOAT")
    ));

    private static final CsvSchema MIXED_SCHEMA = new CsvSchema(List.of(
            new ColumnDefinition("amount", "DOUBLE"),
            new ColumnDefinition("label", "VARCHAR"),
            new ColumnDefinition("count", "INTEGER"),
            new ColumnDefinition("active", "BOOLEAN")
    ));

    // ========== Requirement 2.1: Missing column is rejected ==========

    @Nested
    @DisplayName("Missing column validation (Requirement 2.1)")
    class MissingColumnTests {

        @Test
        @DisplayName("Left column not in schema is rejected")
        void missingLeftColumn() {
            String sql = "SELECT *, nonexistent + quantity AS total FROM data";

            assertThatThrownBy(() -> validator.validate(sql, NUMERIC_SCHEMA))
                    .isInstanceOf(SchemaValidationException.class)
                    .hasMessageContaining("nonexistent");
        }

        @Test
        @DisplayName("Right column not in schema is rejected")
        void missingRightColumn() {
            String sql = "SELECT *, price * unknown_col AS total FROM data";

            assertThatThrownBy(() -> validator.validate(sql, NUMERIC_SCHEMA))
                    .isInstanceOf(SchemaValidationException.class)
                    .hasMessageContaining("unknown_col");
        }

        @Test
        @DisplayName("Both columns missing from schema are rejected")
        void bothColumnsMissing() {
            String sql = "SELECT *, foo + bar AS result FROM data";

            assertThatThrownBy(() -> validator.validate(sql, NUMERIC_SCHEMA))
                    .isInstanceOf(SchemaValidationException.class);
        }

        @ParameterizedTest
        @ValueSource(strings = {"+", "-", "*"})
        @DisplayName("Missing column rejected for all non-division operators")
        void missingColumnAllOperators(String operator) {
            String sql = String.format("SELECT *, missing_col %s quantity AS result FROM data", operator);

            assertThatThrownBy(() -> validator.validate(sql, NUMERIC_SCHEMA))
                    .isInstanceOf(SchemaValidationException.class)
                    .hasMessageContaining("missing_col");
        }
    }

    // ========== Requirement 2.2: Non-numeric column is rejected ==========

    @Nested
    @DisplayName("Non-numeric column validation (Requirement 2.2)")
    class NonNumericColumnTests {

        @Test
        @DisplayName("VARCHAR column on left side is rejected")
        void varcharLeftColumn() {
            String sql = "SELECT *, label + amount AS result FROM data";

            assertThatThrownBy(() -> validator.validate(sql, MIXED_SCHEMA))
                    .isInstanceOf(SchemaValidationException.class)
                    .hasMessageContaining("non-numeric");
        }

        @Test
        @DisplayName("VARCHAR column on right side is rejected")
        void varcharRightColumn() {
            String sql = "SELECT *, amount * label AS result FROM data";

            assertThatThrownBy(() -> validator.validate(sql, MIXED_SCHEMA))
                    .isInstanceOf(SchemaValidationException.class)
                    .hasMessageContaining("non-numeric");
        }

        @Test
        @DisplayName("BOOLEAN column in arithmetic is rejected")
        void booleanColumn() {
            String sql = "SELECT *, active + count AS result FROM data";

            assertThatThrownBy(() -> validator.validate(sql, MIXED_SCHEMA))
                    .isInstanceOf(SchemaValidationException.class)
                    .hasMessageContaining("non-numeric");
        }

        @Test
        @DisplayName("Error message identifies the offending column type")
        void errorMessageContainsType() {
            String sql = "SELECT *, label - amount AS result FROM data";

            assertThatThrownBy(() -> validator.validate(sql, MIXED_SCHEMA))
                    .isInstanceOf(SchemaValidationException.class)
                    .hasMessageContaining("VARCHAR");
        }
    }

    // ========== Requirement 2.3: Output name conflict is rejected ==========

    @Nested
    @DisplayName("Output name conflict validation (Requirement 2.3)")
    class OutputNameConflictTests {

        @Test
        @DisplayName("Output column name matching existing column is rejected")
        void conflictingOutputName() {
            String sql = "SELECT *, price + quantity AS discount FROM data";

            assertThatThrownBy(() -> validator.validate(sql, NUMERIC_SCHEMA))
                    .isInstanceOf(SchemaValidationException.class)
                    .hasMessageContaining("conflicts");
        }

        @Test
        @DisplayName("Case-insensitive conflict is rejected")
        void caseInsensitiveConflict() {
            String sql = "SELECT *, price + quantity AS PRICE FROM data";

            assertThatThrownBy(() -> validator.validate(sql, NUMERIC_SCHEMA))
                    .isInstanceOf(SchemaValidationException.class)
                    .hasMessageContaining("conflicts");
        }

        @Test
        @DisplayName("Non-conflicting output name passes validation")
        void nonConflictingOutputName() {
            String sql = "SELECT *, price + quantity AS total FROM data";

            assertDoesNotThrow(() -> validator.validate(sql, NUMERIC_SCHEMA));
        }
    }

    // ========== Valid computed column operations pass ==========

    @Nested
    @DisplayName("Valid computed column operations")
    class ValidOperationTests {

        @ParameterizedTest
        @ValueSource(strings = {"+", "-", "*"})
        @DisplayName("Valid arithmetic with non-division operators passes")
        void validArithmeticOperations(String operator) {
            String sql = String.format("SELECT *, price %s quantity AS result FROM data", operator);

            assertDoesNotThrow(() -> validator.validate(sql, NUMERIC_SCHEMA));
        }

        @Test
        @DisplayName("Valid division with NULLIF passes")
        void validDivisionWithNullif() {
            String sql = "SELECT *, price / NULLIF(quantity, 0) AS ratio FROM data";

            assertDoesNotThrow(() -> validator.validate(sql, NUMERIC_SCHEMA));
        }
    }
}
