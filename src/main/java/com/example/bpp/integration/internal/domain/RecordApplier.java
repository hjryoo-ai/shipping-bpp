package com.example.bpp.integration.internal.domain;

import com.example.bpp.masterdata.FxRateIngestion;
import com.example.bpp.masterdata.FxRateRecord;
import com.example.bpp.performance.ActualIngestion;
import com.example.bpp.performance.ActualRecord;
import com.example.bpp.shared.IngestOutcome;
import com.example.bpp.shared.Period;
import com.example.bpp.shared.RejectReason;
import com.example.bpp.voyage.VoyageIngestion;
import com.example.bpp.voyage.VoyageRecord;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.stream.Collectors;
import org.springframework.stereotype.Component;
import tools.jackson.core.JacksonException;
import tools.jackson.core.exc.StreamReadException;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.ObjectReader;
import tools.jackson.databind.exc.MismatchedInputException;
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

    /**
     * Which field and what it should be, in words of this module. The detail is shown by
     * {@code GET /integration/loads/{id}}, so Jackson's own message is never used: it quotes the value
     * received and names Java classes ({@code docs/05-integration-batch.md} section 4, "반영").
     */
    static String describe(JacksonException e) {
        String field = e.getPath().stream()
                .map(reference -> reference.getPropertyName() != null
                        ? reference.getPropertyName()
                        : "[" + reference.getIndex() + "]")
                .collect(Collectors.joining("."));
        String why = switch (e) {
            case StreamReadException _ -> "is not valid JSON";
            case MismatchedInputException mismatch -> expected(mismatch.getTargetType());
            default -> "is invalid";
        };
        String detail = (field.isEmpty() ? "record" : field) + ": " + why;
        return detail.length() <= MAX_DETAIL_LENGTH ? detail : detail.substring(0, MAX_DETAIL_LENGTH);
    }

    private static String expected(Class<?> type) {
        if (type == null) {
            return "has the wrong type";
        }
        if (type == BigDecimal.class) {
            return "must be a decimal number written as a JSON string";
        }
        if (type == Period.class) {
            return "must be a month in the form yyyy-MM";
        }
        if (type == Instant.class) {
            return "must be an ISO-8601 instant";
        }
        if (type == LocalDate.class) {
            return "must be a date in the form yyyy-MM-dd";
        }
        if (type == Boolean.class || type == boolean.class) {
            return "must be true or false";
        }
        if (type == String.class) {
            return "must be a text";
        }
        if (type.isRecord()) {
            return "must be a JSON object";
        }
        return "has the wrong type";
    }
}
