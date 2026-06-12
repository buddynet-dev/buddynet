package com.amazon.aws.tray_app.source.query;

import com.amazon.aws.tray_app.source.query.validation.QueryValidatorService;
import com.amazon.aws.tray_app.source.schema.ColumnDefinition;
import com.amazon.aws.tray_app.source.schema.CsvSchema;
import com.amazon.aws.tray_app.source.schema.SchemaValidationException;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.*;
import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;

/**
 * Unit tests for concat column validation in QueryValidatorService.
 * Hand-crafted schemas covering:
 * - Missing column (Requirement 2.1)
 * - Non-VARCHAR column (Requirement 2.2)
 * - Conflicting output name (Requirement 2.3)
 */
class ConcatColumnValidationUnitTest {

    private final QueryValidatorService validator = new QueryValidatorService();

    private static final CsvSchema STRING_SCHEMA = new CsvSchema(List.of(
            new ColumnDefinition("first_name", "VARCHAR"),
            new ColumnDefinition("last_name", "VARCHAR"),
            new ColumnDefinition("city", "TEXT")
    ));

    private static final CsvSchema MIXED_SCHEMA = new CsvSchema(List.of(
            new ColumnDefinition("name", "VARCHAR"),
            new ColumnDefinition("age", "INTEGER"),
            new ColumnDefinition("email", "VARCHAR"),
            new ColumnDefinition("score", "DOUBLE")
    ));

    // ========== Requirement 2.1: Missing column is rejected ==========

    @Nested
    @DisplayName("Missing column validation (Requirement 2.1)")
    class MissingColumnTests {

        @Test
        @DisplayName("Column not in schema is rejected")
        void missingColumn() {
            String sql = "SELECT *, CONCAT_WS(' ', \"first_name\", \"nonexistent\") AS \"full\" FROM data";

            assertThatThrownBy(() -> validator.validate(sql, STRING_SCHEMA))
                    .isInstanceOf(SchemaValidationException.class)
                    .hasMessageContaining("nonexistent");
        }

        @Test
        @DisplayName("First column argument missing from schema is rejected")
        void missingFirstColumnArgument() {
            String sql = "SELECT *, CONCAT_WS(' ', \"unknown\", \"last_name\") AS \"full\" FROM data";

            assertThatThrownBy(() -> validator.validate(sql, STRING_SCHEMA))
                    .isInstanceOf(SchemaValidationException.class)
                    .hasMessageContaining("unknown");
        }

        @Test
        @DisplayName("Error message identifies the missing column name")
        void errorMessageContainsMissingColumnName() {
            String sql = "SELECT *, CONCAT_WS('-', \"first_name\", \"zip_code\") AS \"result\" FROM data";

            assertThatThrownBy(() -> validator.validate(sql, STRING_SCHEMA))
                    .isInstanceOf(SchemaValidationException.class)
                    .hasMessageContaining("zip_code");
        }
    }

    // ========== Requirement 2.2: Non-string column is rejected ==========

    @Nested
    @DisplayName("Non-string column validation (Requirement 2.2)")
    class NonStringColumnTests {

        @Test
        @DisplayName("INTEGER column in CONCAT_WS is rejected")
        void integerColumnRejected() {
            String sql = "SELECT *, CONCAT_WS(' ', \"name\", \"age\") AS \"result\" FROM data";

            assertThatThrownBy(() -> validator.validate(sql, MIXED_SCHEMA))
                    .isInstanceOf(SchemaValidationException.class)
                    .hasMessageContaining("non-string");
        }

        @Test
        @DisplayName("DOUBLE column in CONCAT_WS is rejected")
        void doubleColumnRejected() {
            String sql = "SELECT *, CONCAT_WS(' ', \"name\", \"score\") AS \"result\" FROM data";

            assertThatThrownBy(() -> validator.validate(sql, MIXED_SCHEMA))
                    .isInstanceOf(SchemaValidationException.class)
                    .hasMessageContaining("non-string");
        }

        @Test
        @DisplayName("Error message identifies the offending column type")
        void errorMessageContainsType() {
            String sql = "SELECT *, CONCAT_WS(' ', \"name\", \"age\") AS \"result\" FROM data";

            assertThatThrownBy(() -> validator.validate(sql, MIXED_SCHEMA))
                    .isInstanceOf(SchemaValidationException.class)
                    .hasMessageContaining("INTEGER");
        }
    }

    // ========== Requirement 2.3: Output name conflict is rejected ==========

    @Nested
    @DisplayName("Output name conflict validation (Requirement 2.3)")
    class OutputNameConflictTests {

        @Test
        @DisplayName("Output column name matching existing column is rejected")
        void conflictingOutputName() {
            String sql = "SELECT *, CONCAT_WS(' ', \"first_name\", \"last_name\") AS \"city\" FROM data";

            assertThatThrownBy(() -> validator.validate(sql, STRING_SCHEMA))
                    .isInstanceOf(SchemaValidationException.class)
                    .hasMessageContaining("conflicts");
        }

        @Test
        @DisplayName("Case-insensitive conflict is rejected")
        void caseInsensitiveConflict() {
            String sql = "SELECT *, CONCAT_WS(' ', \"first_name\", \"last_name\") AS \"FIRST_NAME\" FROM data";

            assertThatThrownBy(() -> validator.validate(sql, STRING_SCHEMA))
                    .isInstanceOf(SchemaValidationException.class)
                    .hasMessageContaining("conflicts");
        }

        @Test
        @DisplayName("Non-conflicting output name passes validation")
        void nonConflictingOutputName() {
            String sql = "SELECT *, CONCAT_WS(' ', \"first_name\", \"last_name\") AS \"full_name\" FROM data";

            assertDoesNotThrow(() -> validator.validate(sql, STRING_SCHEMA));
        }
    }

    // ========== Valid concat column operations pass ==========

    @Nested
    @DisplayName("Valid concat column operations")
    class ValidOperationTests {

        @Test
        @DisplayName("Valid CONCAT_WS with two string columns passes")
        void validTwoColumns() {
            String sql = "SELECT *, CONCAT_WS(' ', \"first_name\", \"last_name\") AS \"full_name\" FROM data";

            assertDoesNotThrow(() -> validator.validate(sql, STRING_SCHEMA));
        }

        @Test
        @DisplayName("Valid CONCAT_WS with three string columns passes")
        void validThreeColumns() {
            String sql = "SELECT *, CONCAT_WS(', ', \"first_name\", \"last_name\", \"city\") AS \"full_address\" FROM data";

            assertDoesNotThrow(() -> validator.validate(sql, STRING_SCHEMA));
        }

        @Test
        @DisplayName("Valid CONCAT_WS with space separator passes")
        void validSpaceSeparator() {
            String sql = "SELECT *, CONCAT_WS(' ', \"first_name\", \"last_name\") AS \"combined\" FROM data";

            assertDoesNotThrow(() -> validator.validate(sql, STRING_SCHEMA));
        }

        @Test
        @DisplayName("Valid CONCAT_WS with multiple VARCHAR columns passes")
        void validMultipleVarcharColumns() {
            String sql = "SELECT *, CONCAT_WS(' ', \"name\", \"email\") AS \"contact\" FROM data";

            assertDoesNotThrow(() -> validator.validate(sql, MIXED_SCHEMA));
        }
    }
}
