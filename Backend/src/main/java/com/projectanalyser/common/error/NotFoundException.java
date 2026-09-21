package com.projectanalyser.common.error;

import org.springframework.http.HttpStatus;

public class NotFoundException extends ApplicationException {

    public NotFoundException(String message) {
        super(HttpStatus.NOT_FOUND, message);
    }

    public static NotFoundException repository(Object id) {
        return new NotFoundException("No repository with id " + id);
    }
}
