package com.example.bpp.voyage.internal.web;

import com.example.bpp.voyage.VoyagePage;
import java.util.List;

/** The inline page object of {@code listVoyages}. */
record VoyagePageResponse(List<VoyageResponse> items, int page, int size, long totalItems) {

    static VoyagePageResponse of(VoyagePage page) {
        return new VoyagePageResponse(page.items().stream().map(VoyageResponse::of).toList(), page.page(),
                page.size(), page.totalItems());
    }
}
