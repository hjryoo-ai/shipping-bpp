package com.example.bpp.integration.internal.domain;

import com.example.bpp.masterdata.FxRateIngestion;
import com.example.bpp.masterdata.FxRateRecord;
import com.example.bpp.performance.ActualIngestion;
import com.example.bpp.performance.ActualRecord;
import com.example.bpp.shared.IngestOutcome;
import com.example.bpp.shared.RejectReason;
import com.example.bpp.voyage.VoyageIngestion;
import com.example.bpp.voyage.VoyageRecord;
import java.util.stream.Collectors;
import org.springframework.stereotype.Component;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.ObjectReader;
import tools.jackson.databind.json.JsonMapper;

/**
 * Converts a staged payload into the business record of its feed and hands it to the owning module's
 * ingestion API. This module never writes business tables itself ({@code docs/05-integration-batch.md}
 * section 4, "반영").
 *
 * <p>A payload that does not convert is {@code REJECTED INVALID_PAYLOAD} (INV-L4). Unknown fields are
 * ignored. An unexpected exception of the ingestion API is thrown on; its savepoint is already rolled
 * back, so the caller's transaction is still usable.
 */
@Component
class RecordApplier {

    private static final int MAX_DETAIL_LENGTH = 500;

    private final VoyageIngestion voyages;
    private final ActualIngestion actuals;
    private final FxRateIngestion fxRates;
    private final ObjectReader voyageReader;
    private final ObjectReader actualReader;
    private final ObjectReader fxRateReader;

    RecordApplier(VoyageIngestion voyages, ActualIngestion actuals, FxRateIngestion fxRates, JsonMapper json) {
        this.voyages = voyages;
        this.actuals = actuals;
        this.fxRates = fxRates;
        this.voyageReader = reader(json, VoyageRecord.class);
        this.actualReader = reader(json, ActualRecord.class);
        this.fxRateReader = reader(json, FxRateRecord.class);
    }

    IngestOutcome apply(SourceSystem source, Feed feed, String payload, long loadBatchId) {
        try {
            return switch (feed) {
                case VOYAGES -> voyages.ingest(source.name(), voyageReader.<VoyageRecord>readValue(payload));
                case ACTUALS -> actuals.ingest(source.name(), actualReader.<ActualRecord>readValue(payload), loadBatchId);
                case FX_RATES -> fxRates.ingest(fxRateReader.<FxRateRecord>readValue(payload));
            };
        } catch (JacksonException e) {
            return new IngestOutcome.Rejected(RejectReason.INVALID_PAYLOAD, describe(e));
        }
    }

    private static ObjectReader reader(JsonMapper json, Class<?> type) {
        return json.readerFor(type)
                .without(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES)
                .with(DeserializationFeature.FAIL_ON_TRAILING_TOKENS);
    }

    /** Which field and why, without the payload. */
    static String describe(JacksonException e) {
        String field = e.getPath().stream()
                .map(reference -> reference.getPropertyName() != null
                        ? reference.getPropertyName()
                        : "[" + reference.getIndex() + "]")
                .collect(Collectors.joining("."));
        String message = e.getOriginalMessage();
        String detail = (field.isEmpty() ? "" : field + ": ") + (message == null ? e.getClass().getSimpleName() : message);
        return detail.length() <= MAX_DETAIL_LENGTH ? detail : detail.substring(0, MAX_DETAIL_LENGTH);
    }
}
