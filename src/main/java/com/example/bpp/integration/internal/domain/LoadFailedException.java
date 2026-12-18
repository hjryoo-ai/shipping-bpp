package com.example.bpp.integration.internal.domain;

/** A load could not finish: the source could not be read, or a batch ended {@code FAILED}. Ends the job {@code FAILED}. */
public class LoadFailedException extends RuntimeException {

    public LoadFailedException(String message) {
        super(message);
    }

    public LoadFailedException(String message, Throwable cause) {
        super(message, cause);
    }
}
