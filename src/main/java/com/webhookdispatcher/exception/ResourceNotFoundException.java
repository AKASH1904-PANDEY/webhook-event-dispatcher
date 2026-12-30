package com.webhookdispatcher.exception;

/**
 * Thrown when a requested domain resource cannot be found (mapped to HTTP 404).
 */
public class ResourceNotFoundException extends RuntimeException {

    public ResourceNotFoundException(String resourceName, Object identifier) {
        super(resourceName + " not found with id: " + identifier);
    }
}
