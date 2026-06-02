package com.amazon.aws.tray_app.source.file;

import com.amazon.aws.tray_app.source.schema.CsvSchema;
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
}
