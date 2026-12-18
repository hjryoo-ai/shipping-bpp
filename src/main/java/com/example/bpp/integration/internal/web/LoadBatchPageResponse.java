package com.example.bpp.integration.internal.web;

import com.example.bpp.integration.internal.domain.LoadBatchPage;
import java.util.List;

/** The inline page object of {@code listLoads}. */
record LoadBatchPageResponse(List<LoadBatchResponse> items, int page, int size, long totalItems) {

    static LoadBatchPageResponse of(LoadBatchPage page) {
        return new LoadBatchPageResponse(page.items().stream().map(LoadBatchResponse::of).toList(), page.page(),
                page.size(), page.totalItems());
    }
}
