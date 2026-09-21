package com.projectanalyser.common.error;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.servlet.resource.NoResourceFoundException;

import java.net.URI;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Single place where exceptions become HTTP responses.
 *
 * Everything is returned as RFC 7807 ProblemDetail, so clients get one error
 * shape regardless of which layer failed. Unexpected exceptions are logged with
 * a stack trace and returned without one - internals do not belong in a response
 * body, and leaking them is how stack traces end up in bug reports from users.
 */
@RestControllerAdvice
public class GlobalExceptionHandler {

    private static final Logger log = LoggerFactory.getLogger(GlobalExceptionHandler.class);
    private static final URI TYPE_VALIDATION = URI.create("urn:analyser:validation-failed");

    @ExceptionHandler(ApplicationException.class)
    public ProblemDetail handleApplication(ApplicationException ex) {
        // Expected failures: log at a level that does not page anyone.
        log.debug("Handled {}: {}", ex.getClass().getSimpleName(), ex.getMessage());
        ProblemDetail problem = ProblemDetail.forStatusAndDetail(ex.getStatus(), ex.getMessage());
        problem.setTitle(titleFor(ex.getStatus()));
        if (ex instanceof ExternalServiceException external) {
            problem.setProperty("service", external.getService());
        }
        return problem;
    }

    @ExceptionHandler(MethodArgumentNotValidException.class)
    public ProblemDetail handleValidation(MethodArgumentNotValidException ex) {
        Map<String, String> fieldErrors = new LinkedHashMap<>();
        ex.getBindingResult().getFieldErrors().forEach(error ->
                fieldErrors.putIfAbsent(error.getField(), error.getDefaultMessage()));

        ProblemDetail problem = ProblemDetail.forStatusAndDetail(
                HttpStatus.BAD_REQUEST, "One or more fields are invalid.");
        problem.setTitle("Validation failed");
        problem.setType(TYPE_VALIDATION);
        problem.setProperty("errors", fieldErrors);
        return problem;
    }

    /**
     * A request for something that is not here is a 404, not a server fault.
     *
     * Without this the catch-all below claims it, so a browser asking for
     * {@code /favicon.ico} - or for {@code /} on the backend port, which is
     * where OAuth lands before the SPA takes over - produces a 500 and a full
     * stack trace logged as "Unhandled exception". The response is wrong and the
     * log entry is worse: it is the loudest thing in the file during a session
     * where nothing is actually broken, which is how real errors get missed.
     */
    @ExceptionHandler(NoResourceFoundException.class)
    public ProblemDetail handleMissingResource(NoResourceFoundException ex) {
        log.debug("No handler for {}", ex.getResourcePath());
        ProblemDetail problem = ProblemDetail.forStatusAndDetail(
                HttpStatus.NOT_FOUND, "No such resource.");
        problem.setTitle(titleFor(HttpStatus.NOT_FOUND));
        return problem;
    }

    @ExceptionHandler(Exception.class)
    public ProblemDetail handleUnexpected(Exception ex) {
        log.error("Unhandled exception", ex);
        ProblemDetail problem = ProblemDetail.forStatusAndDetail(
                HttpStatus.INTERNAL_SERVER_ERROR, "An unexpected error occurred.");
        problem.setTitle("Internal server error");
        return problem;
    }

    private static String titleFor(HttpStatus status) {
        return status.getReasonPhrase();
    }
}
