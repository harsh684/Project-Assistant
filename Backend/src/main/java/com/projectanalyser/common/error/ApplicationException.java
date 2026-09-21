package com.projectanalyser.common.error;

import org.springframework.http.HttpStatus;

/**
 * Base for errors this application raises deliberately.
 *
 * Carrying the status on the exception keeps the mapping to HTTP in one place
 * ({@link GlobalExceptionHandler}) instead of scattering ResponseEntity
 * construction through the service layer.
 */
public abstract class ApplicationException extends RuntimeException {

    private final HttpStatus status;

    protected ApplicationException(HttpStatus status, String message) {
        super(message);
        this.status = status;
    }

    protected ApplicationException(HttpStatus status, String message, Throwable cause) {
        super(message, cause);
        this.status = status;
    }

    public HttpStatus getStatus() {
        return status;
    }
}
