package com.example.bpp.integration.internal.domain;

import java.util.List;

/** One page of load batches, newest first. */
public record LoadBatchPage(List<LoadBatchView> items, int page, int size, long totalItems) {

    public LoadBatchPage {
        items = List.copyOf(items);
    }
}
