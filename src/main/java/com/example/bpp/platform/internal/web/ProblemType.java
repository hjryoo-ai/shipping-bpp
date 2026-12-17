package com.example.bpp.platform.internal.web;

import org.springframework.http.HttpStatus;

/** The error codes of {@code docs/01-architecture.md} section 8. Keep both in step. */
public enum ProblemType {
    VALIDATION_FAILED("validation-failed", HttpStatus.BAD_REQUEST, "Validation failed"),
    UNAUTHORIZED("unauthorized", HttpStatus.UNAUTHORIZED, "Unauthorized"),
    FORBIDDEN("forbidden", HttpStatus.FORBIDDEN, "Forbidden"),
    NOT_FOUND("not-found", HttpStatus.NOT_FOUND, "Not found"),
    METHOD_NOT_ALLOWED("method-not-allowed", HttpStatus.METHOD_NOT_ALLOWED, "Method not allowed"),
    NOT_ACCEPTABLE("not-acceptable", HttpStatus.NOT_ACCEPTABLE, "Not acceptable"),
    PLAN_VERSION_NOT_DRAFT("plan-version-not-draft", HttpStatus.CONFLICT, "Plan version is not a draft"),
    PERIOD_CLOSED("period-closed", HttpStatus.CONFLICT, "Period is closed"),
    FX_RATE_SET_LOCKED("fx-rate-set-locked", HttpStatus.CONFLICT, "FX rate set is locked"),
    LOAD_IN_PROGRESS("load-in-progress", HttpStatus.CONFLICT, "Load already in progress"),
    OPTIMISTIC_LOCK("optimistic-lock", HttpStatus.CONFLICT, "Concurrent modification"),
    UNSUPPORTED_MEDIA_TYPE("unsupported-media-type", HttpStatus.UNSUPPORTED_MEDIA_TYPE, "Unsupported media type"),
    PLAN_VERSION_NOT_CONFIRMABLE(
            "plan-version-not-confirmable", HttpStatus.UNPROCESSABLE_CONTENT, "Plan version cannot be confirmed"),
    FX_RATE_MISSING("fx-rate-missing", HttpStatus.UNPROCESSABLE_CONTENT, "FX rate missing"),
    CLOSE_PRECONDITIONS_FAILED(
            "close-preconditions-failed", HttpStatus.UNPROCESSABLE_CONTENT, "Close preconditions not met"),
    INTERNAL_ERROR("internal-error", HttpStatus.INTERNAL_SERVER_ERROR, "Internal error");

    static final String TYPE_PREFIX = "urn:bpp:problem:";

    private final String code;
    private final HttpStatus status;
    private final String title;

    ProblemType(String code, HttpStatus status, String title) {
        this.code = code;
        this.status = status;
        this.title = title;
    }

    public String code() {
        return code;
    }

    public HttpStatus status() {
        return status;
    }

    public String title() {
        return title;
    }

    /** {@code urn:bpp:problem:<code>}. */
    public String type() {
        return TYPE_PREFIX + code;
    }
}
