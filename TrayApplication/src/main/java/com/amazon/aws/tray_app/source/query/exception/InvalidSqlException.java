package com.amazon.aws.tray_app.source.query.exception;

/**
 * Exception thrown when SQL syntax is invalid.
 */
public class InvalidSqlException extends Exception {
    
    public InvalidSqlException(String message) {
        super(message);
    }

    public InvalidSqlException(String message, Throwable cause) {
        super(message, cause);
    }
}
