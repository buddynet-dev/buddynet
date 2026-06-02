package com.amazon.aws.tray_app.source.job.result;

import com.amazon.aws.tray_app.worker.result.QueryResult;
import org.springframework.stereotype.Component;

/**
 * Converts merged SQL results into CSV content returned by the download endpoint.
 */
@Component
final class QueryResultCsvSerializer {

    String serialize(QueryResult result) {
        StringBuilder csv = new StringBuilder();
        appendRow(csv, result.columns());
        for (var row : result.rows()) {
            appendRow(csv, row);
        }
        return csv.toString();
    }

    private void appendRow(StringBuilder csv, Iterable<?> values) {
        boolean first = true;
        for (Object value : values) {
            if (!first) {
                csv.append(',');
            }
            csv.append(escape(value));
            first = false;
        }
        csv.append('\n');
    }

    private String escape(Object value) {
        if (value == null) {
            return "";
        }

        String text = String.valueOf(value);
        if (!text.contains(",") && !text.contains("\"") && !text.contains("\n") && !text.contains("\r")) {
            return text;
        }

        return "\"" + text.replace("\"", "\"\"") + "\"";
    }
}
