package com.example.bpp.integration.internal.domain;

import com.example.bpp.integration.internal.persistence.LoadBatchRepository;
import com.example.bpp.integration.internal.persistence.StagedRecordRepository;
import java.util.List;
import java.util.Optional;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Reads load batches for {@code GET /integration/loads} and {@code GET /integration/loads/{id}}. */
@Service
@Transactional(readOnly = true)
public class LoadQueries {

    /** {@code LoadBatchDetail.rejected} holds at most this many records. */
    public static final int MAX_REJECTED = 200;

    private static final int MAX_PAGE_SIZE = 200;

    private final LoadBatchRepository batches;
    private final StagedRecordRepository staged;

    LoadQueries(LoadBatchRepository batches, StagedRecordRepository staged) {
        this.batches = batches;
        this.staged = staged;
    }

    /** Newest first. Filters are optional. */
    public LoadBatchPage list(SourceSystem source, LoadStatus status, int page, int size) {
        if (page < 0) {
            throw new IllegalArgumentException("page must not be negative: " + page);
        }
        if (size < 1 || size > MAX_PAGE_SIZE) {
            throw new IllegalArgumentException("size must be between 1 and " + MAX_PAGE_SIZE + ": " + size);
        }
        long total = batches.count(source, status);
        return new LoadBatchPage(batches.findPage(source, status, size, (long) page * size), page, size, total);
    }

    public Optional<LoadBatchView> find(long loadBatchId) {
        return batches.find(loadBatchId);
    }

    /** The first {@value #MAX_REJECTED} rejected records of a batch, in received order. */
    public List<RejectedRecordView> rejected(long loadBatchId) {
        return staged.findRejected(loadBatchId, MAX_REJECTED);
    }
}
