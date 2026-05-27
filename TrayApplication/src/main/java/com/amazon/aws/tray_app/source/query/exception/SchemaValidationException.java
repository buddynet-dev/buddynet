package com.amazon.aws.tray_app.source.query.exception;

/**
 * Exception thrown when column references in the query don't match the CSV schema.
 */
public class SchemaValidationException extends Exception {
    
    public SchemaValidationException(String message) {
        super(message);
    }

    public SchemaValidationException(String message, Throwable cause) {
        super(message, cause);
    }
}
