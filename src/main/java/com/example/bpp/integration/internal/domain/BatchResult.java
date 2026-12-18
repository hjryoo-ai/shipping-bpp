package com.example.bpp.integration.internal.domain;

/**
 * How a load batch ended.
 *
 * @param reason why it did not end {@code APPLIED}; {@code null} when it did
 */
record BatchResult(LoadBatchView batch, String reason) {

    LoadStatus status() {
        return batch.status();
    }
}
