package com.amazon.aws.tray_app.source.query;

import com.amazon.aws.tray_app.source.query.validation.QueryValidatorService;
import com.amazon.aws.tray_app.source.schema.ColumnDefinition;
import com.amazon.aws.tray_app.source.schema.CsvSchema;
import com.amazon.aws.tray_app.source.schema.SchemaValidationException;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.util.List;

import static org.assertj.core.api.Assertions.*;
import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;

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

    @Test
    @DisplayName("Missing column in schema is rejected")
    void missingColumnIsRejected() {
        assertThatThrownBy(() -> validator.validate(
                "SELECT *, nonexistent + quantity AS total FROM data", NUMERIC_SCHEMA))
                .isInstanceOf(SchemaValidationException.class)
                .hasMessageContaining("nonexistent");

        assertThatThrownBy(() -> validator.validate(
                "SELECT *, price * unknown_col AS total FROM data", NUMERIC_SCHEMA))
                .isInstanceOf(SchemaValidationException.class)
                .hasMessageContaining("unknown_col");
    }

    @Test
    @DisplayName("Non-numeric column (VARCHAR/BOOLEAN) in arithmetic is rejected")
    void nonNumericColumnIsRejected() {
        assertThatThrownBy(() -> validator.validate(
                "SELECT *, label + amount AS result FROM data", MIXED_SCHEMA))
                .isInstanceOf(SchemaValidationException.class)
                .hasMessageContaining("non-numeric");

        assertThatThrownBy(() -> validator.validate(
                "SELECT *, active + count AS result FROM data", MIXED_SCHEMA))
                .isInstanceOf(SchemaValidationException.class)
                .hasMessageContaining("non-numeric");
    }

    @Test
    @DisplayName("Output name conflicting with existing column is rejected (case-insensitive)")
    void outputNameConflictIsRejected() {
        assertThatThrownBy(() -> validator.validate(
                "SELECT *, price + quantity AS discount FROM data", NUMERIC_SCHEMA))
                .isInstanceOf(SchemaValidationException.class)
                .hasMessageContaining("conflicts");

        assertThatThrownBy(() -> validator.validate(
                "SELECT *, price + quantity AS PRICE FROM data", NUMERIC_SCHEMA))
                .isInstanceOf(SchemaValidationException.class)
                .hasMessageContaining("conflicts");
    }

    @ParameterizedTest
    @ValueSource(strings = {"+", "-", "*"})
    @DisplayName("Valid arithmetic operations pass validation")
    void validArithmeticPasses(String operator) {
        String sql = String.format("SELECT *, price %s quantity AS result FROM data", operator);
        assertDoesNotThrow(() -> validator.validate(sql, NUMERIC_SCHEMA));
    }

    @Test
    @DisplayName("Valid division with NULLIF passes")
    void validDivisionPasses() {
        assertDoesNotThrow(() -> validator.validate(
                "SELECT *, price / NULLIF(quantity, 0) AS ratio FROM data", NUMERIC_SCHEMA));
    }
}
