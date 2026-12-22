package com.amazon.aws.trayapp.source.schema;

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

    @Test
    void formatsTheDetectedDialectAsReadCsvOptions() {
        CsvSchema schema = new CsvSchema(
                List.of(new ColumnDefinition("hired", "DATE")),
                new CsvDialect(";", "'", "'", "%d/%m/%Y", null));

        assertThat(DuckDbCsvSchemaFormatter.readCsvOptions(schema))
                .isEqualTo("HEADER=true, AUTO_DETECT=false, delim=';', quote='''', escape='''', "
                        + "dateformat='%d/%m/%Y', columns={'hired': 'DATE'}");
    }
}
