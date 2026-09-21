package com.projectanalyser.common.error;

import org.springframework.http.HttpStatus;

/**
 * An upstream we depend on failed: GitHub, the toolbox sidecar, Voyage, Anthropic.
 *
 * Mapped to 502 so that a client can tell "your request was wrong" apart from
 * "something we depend on is down", which is the difference between retrying and
 * fixing the request.
 */
public class ExternalServiceException extends ApplicationException {

    private final String service;

    public ExternalServiceException(String service, String message, Throwable cause) {
        super(HttpStatus.BAD_GATEWAY, message, cause);
        this.service = service;
    }

    public String getService() {
        return service;
    }
}
