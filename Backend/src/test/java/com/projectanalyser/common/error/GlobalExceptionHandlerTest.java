package com.projectanalyser.common.error;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.resource.NoResourceFoundException;

import static org.springframework.http.HttpMethod.GET;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * The mapping from exception to HTTP status, which is easy to get wrong in a way
 * nothing notices: a handler that returns the right message with the wrong
 * status still looks fine in a browser and breaks every client that branches on
 * the code.
 */
class GlobalExceptionHandlerTest {

    @RestController
    static class ThrowingController {

        @GetMapping("/missing")
        String missing() throws NoResourceFoundException {
            throw new NoResourceFoundException(GET, "/missing", "/missing");
        }

        @GetMapping("/not-found")
        String notFound() {
            throw NotFoundException.repository(42);
        }

        @GetMapping("/bad")
        String bad() {
            throw new BadRequestException("Expected a GitHub repository URL.");
        }

        @GetMapping("/boom")
        String boom() {
            throw new IllegalStateException("connection pool exhausted at 10.0.0.4:5432");
        }
    }

    private final MockMvc mvc = MockMvcBuilders
            .standaloneSetup(new ThrowingController())
            .setControllerAdvice(new GlobalExceptionHandler())
            .build();

    @Test
    @DisplayName("a request for something that is not here is a 404, not a server fault")
    void missingResourceIsNotFound() throws Exception {
        // The regression this guards: with no dedicated handler the catch-all
        // claimed it, so a browser asking for /favicon.ico got a 500 and logged
        // a full stack trace as "Unhandled exception" - the loudest thing in the
        // log during a session where nothing was wrong.
        mvc.perform(get("/missing"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.status").value(HttpStatus.NOT_FOUND.value()));
    }

    @Test
    @DisplayName("a deliberate application error carries its own status")
    void applicationExceptionsKeepTheirStatus() throws Exception {
        mvc.perform(get("/not-found")).andExpect(status().isNotFound());
        mvc.perform(get("/bad")).andExpect(status().isBadRequest());
    }

    @Test
    @DisplayName("an unexpected failure is a 500 that says nothing about internals")
    void unexpectedFailuresDoNotLeak() throws Exception {
        // The message names a host and port. That belongs in the log, not in a
        // response body that ends up pasted into a bug report.
        mvc.perform(get("/boom"))
                .andExpect(status().isInternalServerError())
                .andExpect(jsonPath("$.detail").value("An unexpected error occurred."));
    }
}
