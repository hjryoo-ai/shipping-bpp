package com.example.bpp.masterdata.internal.domain;

import com.example.bpp.masterdata.FxRateIngestion;
import com.example.bpp.masterdata.FxRateRecord;
import com.example.bpp.masterdata.FxRateView;
import com.example.bpp.masterdata.internal.persistence.FxRateRepository;
import com.example.bpp.masterdata.internal.persistence.FxRateRepository.SetState;
import com.example.bpp.platform.Savepoints;
import com.example.bpp.shared.IngestOutcome;
import com.example.bpp.shared.RejectReason;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Currency;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.regex.Pattern;
import org.springframework.stereotype.Service;

/**
 * Not {@code @Transactional}: the savepoint, not a participating transaction boundary, isolates a
 * failure, so an exception can never mark the caller's transaction rollback-only.
 */
@Service
class FxRateIngestionService implements FxRateIngestion {

    private static final Pattern CURRENCY = Pattern.compile("^[A-Z]{3}$");

    /** {@code fx_rate.rate_to_usd numeric(19,8)}. */
    private static final int RATE_PRECISION = 19;
    private static final int RATE_SCALE = 8;

    private final FxRateRepository rates;
    private final Savepoints savepoints;

    FxRateIngestionService(FxRateRepository rates, Savepoints savepoints) {
        this.rates = rates;
        this.savepoints = savepoints;
    }

    @Override
    public IngestOutcome ingest(FxRateRecord record) {
        Objects.requireNonNull(record, "record");
        return savepoints.run(() -> apply(record));
    }

    private IngestOutcome apply(FxRateRecord record) {
        List<String> missing = new ArrayList<>();
        if (record.sourceKey() == null || record.sourceKey().isBlank()) {
            missing.add("sourceKey");
        }
        if (record.updatedAt() == null) {
            missing.add("updatedAt");
        }
        if (record.fxRateSetCode() == null) {
            missing.add("fxRateSetCode");
        }
        if (record.period() == null) {
            missing.add("period");
        }
        if (record.currency() == null) {
            missing.add("currency");
        }
        if (record.rateToUsd() == null) {
            missing.add("rateToUsd");
        }
        if (!missing.isEmpty()) {
            return rejected(RejectReason.INVALID_PAYLOAD, "missing required field(s): " + String.join(", ", missing));
        }
        Optional<SetState> found = rates.findSetByCodeForShare(record.fxRateSetCode());
        if (found.isEmpty()) {
            return rejected(RejectReason.UNKNOWN_REFERENCE, "unknown FX rate set " + record.fxRateSetCode());
        }
        SetState set = found.get();
        if (set.locked()) {
            // INV-M1
            return rejected(RejectReason.INVALID_PAYLOAD, "rate set locked: " + record.fxRateSetCode());
        }
        if (!isIsoCurrency(record.currency())) {
            return rejected(RejectReason.INVALID_CURRENCY, "not an ISO 4217 currency code: " + record.currency());
        }
        BigDecimal rate = record.rateToUsd();
        if (rate.signum() <= 0) {
            return rejected(RejectReason.INVALID_PAYLOAD, "rateToUsd must be greater than 0");
        }
        if (!Checks.fits(rate, RATE_PRECISION, RATE_SCALE)) {
            return rejected(RejectReason.INVALID_PAYLOAD, "rateToUsd must have at most 11 integer digits and 8 decimals");
        }
        Optional<BigDecimal> stored = rates.findRate(set.id(), record.period(), record.currency());
        if (stored.isPresent() && stored.get().compareTo(rate) == 0) {
            return new IngestOutcome.Skipped();
        }
        boolean inserted = rates.upsertOne(set.id(), new FxRateView(record.period(), record.currency(), rate));
        return new IngestOutcome.Applied(inserted);
    }

    private static boolean isIsoCurrency(String code) {
        if (!CURRENCY.matcher(code).matches()) {
            return false;
        }
        try {
            Currency.getInstance(code);
            return true;
        } catch (IllegalArgumentException e) {
            return false;
        }
    }

    private static IngestOutcome rejected(RejectReason reason, String detail) {
        return new IngestOutcome.Rejected(reason, detail);
    }
}
