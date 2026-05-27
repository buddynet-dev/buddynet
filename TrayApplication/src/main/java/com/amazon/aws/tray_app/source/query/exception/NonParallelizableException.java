package com.amazon.aws.tray_app.source.query.exception;

/**
 * Exception thrown when a query contains constructs that cannot be correctly parallelized.
 */
public class NonParallelizableException extends Exception {
    
    public NonParallelizableException(String message) {
        super(message);
    }

    public NonParallelizableException(String message, Throwable cause) {
        super(message, cause);
    }
}
