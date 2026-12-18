package com.example.bpp.performance.internal.domain;

/**
 * The close state of a month, the contract's {@code Closing.status}. A month without a
 * {@code period_close} row is {@link #OPEN}; the table stores only {@link #CLOSING} and {@link #CLOSED}.
 */
public enum CloseStatus {
    OPEN,
    CLOSING,
    CLOSED
}
