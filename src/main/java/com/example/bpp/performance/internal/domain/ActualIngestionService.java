package com.example.bpp.performance.internal.domain;

import com.example.bpp.masterdata.AccountView;
import com.example.bpp.masterdata.Accounts;
import com.example.bpp.masterdata.TradeView;
import com.example.bpp.masterdata.Trades;
import com.example.bpp.performance.ActualIngestion;
import com.example.bpp.performance.ActualRecord;
import com.example.bpp.performance.internal.persistence.ActualLineRepository;
import com.example.bpp.performance.internal.persistence.ActualLineRepository.LineWrite;
import com.example.bpp.performance.internal.persistence.ActualLineRepository.StoredLine;
import com.example.bpp.performance.internal.persistence.PeriodCloseRepository;
import com.example.bpp.platform.Savepoints;
import com.example.bpp.shared.IngestOutcome;
import com.example.bpp.shared.Money;
import com.example.bpp.shared.Period;
import com.example.bpp.shared.RejectReason;
import com.example.bpp.voyage.VoyageView;
import com.example.bpp.voyage.Voyages;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Currency;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.TreeSet;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;

/**
 * The check order is the table in {@code docs/05-integration-batch.md} section 4. Not
 * {@code @Transactional}: the savepoint, not a participating transaction boundary, isolates a failure,
 * so an exception can never mark the caller's transaction rollback-only.
 */
@Service
class ActualIngestionService implements ActualIngestion {

    private static final int MAX_SOURCE_SYSTEM = 30;
    private static final int MAX_SOURCE_KEY = 100;
    private static final Pattern CURRENCY = Pattern.compile("^[A-Z]{3}$");

    /** {@code actual_line.value numeric(19,4)}. */
    private static final int VALUE_PRECISION = 19;
    private static final int VALUE_SCALE = 4;

    private final ActualLineRepository lines;
    private final PeriodCloseRepository closes;
    private final Trades trades;
    private final Accounts accounts;
    private final Voyages voyages;
    private final Savepoints savepoints;

    ActualIngestionService(ActualLineRepository lines, PeriodCloseRepository closes, Trades trades,
            Accounts accounts, Voyages voyages, Savepoints savepoints) {
        this.lines = lines;
        this.closes = closes;
        this.trades = trades;
        this.accounts = accounts;
        this.voyages = voyages;
        this.savepoints = savepoints;
    }

    @Override
    public IngestOutcome ingest(String sourceSystem, ActualRecord record, long loadBatchId) {
        Objects.requireNonNull(record, "record");
        if (sourceSystem == null || sourceSystem.isBlank() || sourceSystem.length() > MAX_SOURCE_SYSTEM) {
            throw new IllegalArgumentException("sourceSystem must be 1 to 30 characters: " + sourceSystem);
        }
        try {
            return savepoints.run(() -> apply(sourceSystem, record, loadBatchId));
        } catch (DataIntegrityViolationException e) {
            // The savepoint is rolled back; the caller's transaction goes on. The voyage passed the
            // reference check but was deleted by another transaction before this line was written.
            if (!record.isDeleted() && record.voyageNo() != null
                    && SqlStates.is(e, SqlStates.FOREIGN_KEY_VIOLATION, null)) {
                return rejected(RejectReason.UNKNOWN_REFERENCE, "unknown voyage " + record.voyageNo());
            }
            throw e;
        }
    }

    private IngestOutcome apply(String sourceSystem, ActualRecord record, long loadBatchId) {
        Optional<IngestOutcome> invalid = checkPayload(record);
        if (invalid.isPresent()) {
            return invalid.get();
        }
        Optional<StoredLine> stored = lines.findBySourceForUpdate(sourceSystem, record.sourceKey());

        // INV-A2: neither the incoming month nor the month of the stored line may be closing or closed.
        TreeSet<Period> months = new TreeSet<>();
        if (record.period() != null) {
            months.add(record.period());
        }
        stored.ifPresent(line -> months.add(line.period()));
        List<Period> notOpen = closes.findNotOpen(months);
        if (!notOpen.isEmpty()) {
            return rejected(RejectReason.PERIOD_CLOSED, "period " + notOpen.stream().map(Period::toString)
                    .collect(Collectors.joining(", ")) + " is closing or closed");
        }

        // INV-A1
        if (stored.isPresent() && !stored.get().sourceUpdatedAt().isBefore(record.updatedAt())) {
            return new IngestOutcome.Skipped();
        }

        // INV-A6
        if (record.isDeleted()) {
            if (stored.isEmpty()) {
                return new IngestOutcome.Skipped();
            }
            lines.delete(stored.get().id());
            return new IngestOutcome.Applied(false);
        }

        // INV-A3
        List<String> unknown = new ArrayList<>();
        Optional<TradeView> trade = trades.findByCode(record.tradeCode());
        if (trade.isEmpty()) {
            unknown.add("trade " + record.tradeCode());
        }
        Optional<AccountView> found = accounts.findByCode(record.accountCode());
        if (found.isEmpty()) {
            unknown.add("account " + record.accountCode());
        }
        Long voyageId = null;
        if (record.voyageNo() != null) {
            Optional<VoyageView> voyage = voyages.findByVoyageNo(record.voyageNo());
            if (voyage.isEmpty()) {
                unknown.add("voyage " + record.voyageNo());
            } else {
                voyageId = voyage.get().id();
            }
        }
        if (!unknown.isEmpty()) {
            return rejected(RejectReason.UNKNOWN_REFERENCE, "unknown " + String.join(", ", unknown));
        }
        AccountView account = found.orElseThrow();

        // INV-A4
        String currency = record.currency();
        if (account.isMoney()) {
            if (currency == null) {
                return rejected(RejectReason.INVALID_CURRENCY,
                        "currency is required for MONEY account " + account.code());
            }
            if (!isIsoCurrency(currency)) {
                return rejected(RejectReason.INVALID_CURRENCY,
                        "not an ISO 4217 currency code with fraction digits: " + currency);
            }
        } else if (currency != null) {
            return rejected(RejectReason.INVALID_CURRENCY,
                    "account " + account.code() + " is not MONEY and takes no currency: " + currency);
        }

        // Value: amounts are normalized like plan lines, quantities are never rounded. INV-A5: negatives are fine.
        BigDecimal value;
        if (account.isMoney()) {
            value = Money.of(record.value(), currency).amount();
        } else {
            if (Math.max(record.value().stripTrailingZeros().scale(), 0) > VALUE_SCALE) {
                return rejected(RejectReason.INVALID_PAYLOAD, "value must have at most " + VALUE_SCALE + " decimals");
            }
            value = record.value();
        }
        if (!fits(value)) {
            return rejected(RejectReason.INVALID_PAYLOAD, "value must have at most 15 integer digits");
        }

        LineWrite write = new LineWrite(record.period(), trade.orElseThrow().id(), voyageId, account.id(), value,
                currency, sourceSystem, record.sourceKey(), record.updatedAt(), loadBatchId);
        return lines.upsert(write)
                .<IngestOutcome>map(IngestOutcome.Applied::new)
                .orElseGet(IngestOutcome.Skipped::new);
    }

    /** Required values and formats; a delete needs only its source key and time. */
    private static Optional<IngestOutcome> checkPayload(ActualRecord record) {
        List<String> missing = new ArrayList<>();
        List<String> problems = new ArrayList<>();
        if (record.sourceKey() == null || record.sourceKey().isBlank()) {
            missing.add("sourceKey");
        } else if (record.sourceKey().length() > MAX_SOURCE_KEY) {
            problems.add("sourceKey must be at most " + MAX_SOURCE_KEY + " characters");
        }
        if (record.updatedAt() == null) {
            missing.add("updatedAt");
        }
        if (!record.isDeleted()) {
            if (record.period() == null) {
                missing.add("period");
            }
            if (record.tradeCode() == null) {
                missing.add("tradeCode");
            }
            if (record.accountCode() == null) {
                missing.add("accountCode");
            }
            if (record.value() == null) {
                missing.add("value");
            }
        }
        if (!missing.isEmpty()) {
            problems.addFirst("missing required field(s): " + String.join(", ", missing));
        }
        if (problems.isEmpty()) {
            return Optional.empty();
        }
        return Optional.of(rejected(RejectReason.INVALID_PAYLOAD, String.join("; ", problems)));
    }

    /** INV-P4 and INV-A4: an ISO 4217 code that has default fraction digits (not {@code XXX}). */
    private static boolean isIsoCurrency(String code) {
        if (!CURRENCY.matcher(code).matches()) {
            return false;
        }
        try {
            return Currency.getInstance(code).getDefaultFractionDigits() >= 0;
        } catch (IllegalArgumentException e) {
            return false;
        }
    }

    /** Fits {@code numeric(19,4)} once at most 4 decimals are left. */
    private static boolean fits(BigDecimal value) {
        BigDecimal stripped = value.stripTrailingZeros();
        int integerDigits = stripped.precision() - stripped.scale();
        return integerDigits <= VALUE_PRECISION - VALUE_SCALE;
    }

    private static IngestOutcome rejected(RejectReason reason, String detail) {
        return new IngestOutcome.Rejected(reason, detail);
    }
}
