package com.example.bpp.integration.internal.domain;

import java.math.BigDecimal;
import java.util.List;

/**
 * What staging made of one page.
 *
 * @param records the rows to stage, in received order, without superseded duplicates (INV-L3)
 * @param receivedCount every received record, duplicates and broken ones included (INV-L1)
 * @param receivedTotal the sum of the readable values of every received record (INV-L1)
 */
public record StagingResult(List<StagedRecord> records, int receivedCount, BigDecimal receivedTotal) {

    public StagingResult {
        records = List.copyOf(records);
    }

    public int rejectedCount() {
        return (int) records.stream().filter(record -> record.status() == StageStatus.REJECTED).count();
    }
}
