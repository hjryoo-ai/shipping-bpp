package com.example.bpp.integration.internal.domain;

/**
 * States of a load batch: {@code RECEIVING} to {@code STAGED} to {@code APPLIED}, or
 * {@code RECON_FAILED} or {@code FAILED}. The last three are final.
 */
public enum LoadStatus {
    RECEIVING,
    STAGED,
    APPLIED,
    RECON_FAILED,
    FAILED;

    public boolean isFinished() {
        return this == APPLIED || this == RECON_FAILED || this == FAILED;
    }
}
