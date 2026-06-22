package com.amazon.aws.tray_app.source.query;

import com.amazon.aws.tray_app.source.query.validation.QueryValidatorService;
import com.amazon.aws.tray_app.source.schema.ColumnDefinition;
import com.amazon.aws.tray_app.source.schema.CsvSchema;
import com.amazon.aws.tray_app.source.schema.SchemaValidationException;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.*;
import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;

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

    @Test
    @DisplayName("Missing column in CONCAT_WS is rejected")
    void missingColumnIsRejected() {
        assertThatThrownBy(() -> validator.validate(
                "SELECT *, CONCAT_WS(' ', \"first_name\", \"nonexistent\") AS \"full\" FROM data",
                STRING_SCHEMA))
                .isInstanceOf(SchemaValidationException.class)
                .hasMessageContaining("nonexistent");
    }

    @Test
    @DisplayName("Non-string column (INTEGER/DOUBLE) in CONCAT_WS is rejected")
    void nonStringColumnIsRejected() {
        assertThatThrownBy(() -> validator.validate(
                "SELECT *, CONCAT_WS(' ', \"name\", \"age\") AS \"result\" FROM data",
                MIXED_SCHEMA))
                .isInstanceOf(SchemaValidationException.class)
                .hasMessageContaining("non-string");

        assertThatThrownBy(() -> validator.validate(
                "SELECT *, CONCAT_WS(' ', \"name\", \"score\") AS \"result\" FROM data",
                MIXED_SCHEMA))
                .isInstanceOf(SchemaValidationException.class)
                .hasMessageContaining("non-string");
    }

    @Test
    @DisplayName("Output name conflicting with existing column is rejected (case-insensitive)")
    void outputNameConflictIsRejected() {
        assertThatThrownBy(() -> validator.validate(
                "SELECT *, CONCAT_WS(' ', \"first_name\", \"last_name\") AS \"city\" FROM data",
                STRING_SCHEMA))
                .isInstanceOf(SchemaValidationException.class)
                .hasMessageContaining("conflicts");

        assertThatThrownBy(() -> validator.validate(
                "SELECT *, CONCAT_WS(' ', \"first_name\", \"last_name\") AS \"FIRST_NAME\" FROM data",
                STRING_SCHEMA))
                .isInstanceOf(SchemaValidationException.class)
                .hasMessageContaining("conflicts");
    }

    @Test
    @DisplayName("Valid CONCAT_WS with string columns passes")
    void validConcatPasses() {
        assertDoesNotThrow(() -> validator.validate(
                "SELECT *, CONCAT_WS(' ', \"first_name\", \"last_name\") AS \"full_name\" FROM data",
                STRING_SCHEMA));

        assertDoesNotThrow(() -> validator.validate(
                "SELECT *, CONCAT_WS(', ', \"first_name\", \"last_name\", \"city\") AS \"address\" FROM data",
                STRING_SCHEMA));
    }
}
