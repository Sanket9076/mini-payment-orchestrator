package com.orchestrator.domain.exception;

import org.springframework.http.HttpStatus;

public class ResourceNotFoundException extends OrchestratorException {

    public ResourceNotFoundException(String message) {
        super(HttpStatus.NOT_FOUND, "RESOURCE_NOT_FOUND", message);
    }
}
