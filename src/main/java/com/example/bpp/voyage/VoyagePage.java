package com.example.bpp.voyage;

import java.util.List;

/**
 * One page of voyages.
 *
 * @param page zero-based page number as requested
 * @param size page size as requested
 * @param totalItems voyages matching the filter on all pages
 */
public record VoyagePage(List<VoyageView> items, int page, int size, long totalItems) {

    public VoyagePage {
        items = List.copyOf(items);
    }
}
