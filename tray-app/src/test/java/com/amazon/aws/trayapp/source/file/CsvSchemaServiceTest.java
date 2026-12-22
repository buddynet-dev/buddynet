package com.amazon.aws.trayapp.source.file;

import com.amazon.aws.trayapp.source.schema.CsvDialect;
import com.amazon.aws.trayapp.source.schema.CsvSchema;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class CsvSchemaServiceTest {

    private final CsvSchemaService service = new CsvSchemaService();

    @TempDir
    Path tempDir;

    @Test
    void deriveSchema_readsHeaderFromExistingPath() throws Exception {
        Path csv = tempDir.resolve("data.csv");
        Files.writeString(csv, "id, name ,sales\n1,Alice,10\n");

        CsvSchema schema = service.deriveSchema(csv);

        assertThat(schema.columns())
                .extracting("name")
                .containsExactly("id", "name", "sales");
        assertThat(schema.columns())
                .extracting("type")
                .containsExactly("BIGINT", "VARCHAR", "BIGINT");
    }

    @Test
    void deriveSchema_rejectsEmptyCsv() throws Exception {
        Path csv = tempDir.resolve("empty.csv");
        Files.writeString(csv, "");

        assertThatThrownBy(() -> service.deriveSchema(csv))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("CSV file has no columns");
    }

    @Test
    void deriveSchema_detectsDelimiterAndDateFormat() throws Exception {
        Path csv = tempDir.resolve("european.csv");
        Files.writeString(csv, "id;hired\n1;25/12/2020\n2;03/04/2021\n");

        CsvSchema schema = service.deriveSchema(csv);

        assertThat(schema.columns()).extracting("type").containsExactly("BIGINT", "DATE");
        assertThat(schema.dialect().delimiter()).isEqualTo(";");
        assertThat(schema.dialect().dateFormat()).isEqualTo("%d/%m/%Y");
    }

    @Test
    void deriveSchema_fallsBackToDoubleQuotesWhenNoneAreSampled() throws Exception {
        Path csv = tempDir.resolve("plain.csv");
        Files.writeString(csv, "id,name\n1,Alice\n");

        assertThat(service.deriveSchema(csv).dialect()).isEqualTo(CsvDialect.DEFAULT);
    }
}
