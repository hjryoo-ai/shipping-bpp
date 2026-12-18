package com.example.bpp.integration.internal.domain;

import com.example.bpp.platform.UserVisibleMessage;

/**
 * A load could not finish: the source could not be read, or a batch ended {@code FAILED}. Ends the job
 * {@code FAILED} with this message as {@code errorMessage}, so the message is built only from parts that
 * may be shown to users: ids, source, feed, status and {@link UserVisibleMessage#describe(Throwable)} of a
 * lower exception, never its raw message ({@code docs/05-integration-batch.md} section 4, "작업 결과").
 */
public class LoadFailedException extends RuntimeException implements UserVisibleMessage {

    public LoadFailedException(String message) {
        super(message);
    }

    public LoadFailedException(String message, Throwable cause) {
        super(message, cause);
    }
}
