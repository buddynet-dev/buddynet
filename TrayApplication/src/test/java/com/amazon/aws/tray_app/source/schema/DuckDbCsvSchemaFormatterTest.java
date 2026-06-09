package com.amazon.aws.tray_app.source.schema;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class DuckDbCsvSchemaFormatterTest {

    @Test
    void formatsAndEscapesDuckDbColumnsMap() {
        CsvSchema schema = new CsvSchema(List.of(
                new ColumnDefinition("customer's name", "VARCHAR"),
                new ColumnDefinition("total", "DECIMAL(10, 2)")));

        assertThat(DuckDbCsvSchemaFormatter.columnsMap(schema))
                .isEqualTo("{'customer''s name': 'VARCHAR', 'total': 'DECIMAL(10, 2)'}");
    }
}
