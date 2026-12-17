package com.example.bpp.platform;

/** Job states. {@code SUCCEEDED} and {@code FAILED} are terminal. */
public enum JobStatus {
    QUEUED,
    RUNNING,
    SUCCEEDED,
    FAILED;

    public boolean isTerminal() {
        return this == SUCCEEDED || this == FAILED;
    }
}
