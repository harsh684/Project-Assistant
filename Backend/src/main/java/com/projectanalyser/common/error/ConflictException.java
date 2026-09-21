package com.projectanalyser.common.error;

import org.springframework.http.HttpStatus;

/** The request is valid but the resource is not in a state that allows it. */
public class ConflictException extends ApplicationException {

    public ConflictException(String message) {
        super(HttpStatus.CONFLICT, message);
    }
}
