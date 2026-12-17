package com.example.bpp.voyage.internal.domain;

import com.example.bpp.masterdata.PortView;
import com.example.bpp.masterdata.Ports;
import com.example.bpp.masterdata.TradeView;
import com.example.bpp.masterdata.Trades;
import com.example.bpp.masterdata.VesselView;
import com.example.bpp.masterdata.Vessels;
import com.example.bpp.platform.Savepoints;
import com.example.bpp.shared.IngestOutcome;
import com.example.bpp.shared.RejectReason;
import com.example.bpp.voyage.VoyageIngestion;
import com.example.bpp.voyage.VoyageRecord;
import com.example.bpp.voyage.VoyageStatus;
import com.example.bpp.voyage.internal.persistence.VoyageRepository;
import com.example.bpp.voyage.internal.persistence.VoyageRepository.StoredSource;
import com.example.bpp.voyage.internal.persistence.VoyageRepository.VoyageWrite;
import java.time.Clock;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;

/**
 * The check order is the table in {@code docs/05-integration-batch.md} section 4. Not
 * {@code @Transactional}: the savepoint, not a participating transaction boundary, isolates a failure,
 * so an exception can never mark the caller's transaction rollback-only.
 */
@Service
class VoyageIngestionService implements VoyageIngestion {

    private static final int MAX_SOURCE_SYSTEM = 30;
    private static final int MAX_SOURCE_KEY = 100;
    private static final int MAX_VOYAGE_NO = 30;

    private final VoyageRepository voyages;
    private final Vessels vessels;
    private final Trades trades;
    private final Ports ports;
    private final Savepoints savepoints;
    private final Clock clock;

    VoyageIngestionService(VoyageRepository voyages, Vessels vessels, Trades trades, Ports ports,
            Savepoints savepoints, Clock clock) {
        this.voyages = voyages;
        this.vessels = vessels;
        this.trades = trades;
        this.ports = ports;
        this.savepoints = savepoints;
        this.clock = clock;
    }

    @Override
    public IngestOutcome ingest(String sourceSystem, VoyageRecord record) {
        Objects.requireNonNull(record, "record");
        if (sourceSystem == null || sourceSystem.isBlank() || sourceSystem.length() > MAX_SOURCE_SYSTEM) {
            throw new IllegalArgumentException("sourceSystem must be 1 to 30 characters: " + sourceSystem);
        }
        try {
            return savepoints.run(() -> apply(sourceSystem, record));
        } catch (DataIntegrityViolationException e) {
            // The savepoint is rolled back; the caller's transaction goes on.
            if (record.isDeleted() && SqlStates.is(e, SqlStates.FOREIGN_KEY_VIOLATION, null)) {
                return rejected(RejectReason.INVALID_PAYLOAD,
                        "voyage of source key " + record.sourceKey() + " has actual lines and cannot be deleted");
            }
            if (!record.isDeleted() && SqlStates.is(e, SqlStates.UNIQUE_VIOLATION, "uq_voyage_no")) {
                return voyageNoTaken(record.voyageNo(), "another source key");
            }
            throw e;
        }
    }

    private IngestOutcome apply(String sourceSystem, VoyageRecord record) {
        Optional<IngestOutcome> invalid = checkPayload(record);
        if (invalid.isPresent()) {
            return invalid.get();
        }
        Optional<StoredSource> stored = voyages.findBySourceForUpdate(sourceSystem, record.sourceKey());
        if (stored.isPresent() && !stored.get().sourceUpdatedAt().isBefore(record.updatedAt())) {
            return new IngestOutcome.Skipped();
        }
        if (record.isDeleted()) {
            if (stored.isEmpty()) {
                return new IngestOutcome.Skipped();
            }
            voyages.delete(stored.get().id());
            return new IngestOutcome.Applied(false);
        }

        List<String> unknown = new ArrayList<>();
        Optional<VesselView> vessel = vessels.findByImoNumber(record.vesselImoNumber());
        if (vessel.isEmpty()) {
            unknown.add("vessel " + record.vesselImoNumber());
        }
        Optional<TradeView> trade = trades.findByCode(record.tradeCode());
        if (trade.isEmpty()) {
            unknown.add("trade " + record.tradeCode());
        }
        Optional<PortView> loadPort = port(record.loadPort(), "load port", unknown);
        Optional<PortView> dischargePort = port(record.dischargePort(), "discharge port", unknown);
        if (!unknown.isEmpty()) {
            return rejected(RejectReason.UNKNOWN_REFERENCE, "unknown " + String.join(", ", unknown));
        }

        Optional<String> owner = voyages.findOtherOwnerOfVoyageNo(record.voyageNo(), sourceSystem, record.sourceKey());
        if (owner.isPresent()) {
            return voyageNoTaken(record.voyageNo(), owner.get());
        }

        VoyageWrite write = new VoyageWrite(record.voyageNo(), vessel.orElseThrow().id(), trade.orElseThrow().id(),
                loadPort.map(PortView::id).orElse(null), dischargePort.map(PortView::id).orElse(null),
                record.departureDate(), record.arrivalDate(), VoyageStatus.valueOf(record.status()),
                sourceSystem, record.sourceKey(), record.updatedAt());
        return voyages.upsert(write, clock.instant())
                .<IngestOutcome>map(IngestOutcome.Applied::new)
                .orElseGet(IngestOutcome.Skipped::new);
    }

    /** Required values and formats; a delete needs only its source key and time. */
    private static Optional<IngestOutcome> checkPayload(VoyageRecord record) {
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
            if (record.voyageNo() == null || record.voyageNo().isBlank()) {
                missing.add("voyageNo");
            } else if (record.voyageNo().length() > MAX_VOYAGE_NO) {
                problems.add("voyageNo must be at most " + MAX_VOYAGE_NO + " characters");
            }
            if (record.vesselImoNumber() == null) {
                missing.add("vesselImoNumber");
            }
            if (record.tradeCode() == null) {
                missing.add("tradeCode");
            }
            if (record.departureDate() == null) {
                missing.add("departureDate");
            }
            if (record.arrivalDate() == null) {
                missing.add("arrivalDate");
            }
            if (record.status() == null) {
                missing.add("status");
            } else if (!isStatus(record.status())) {
                problems.add("status must be one of PLANNED, SAILING, COMPLETED, CANCELLED: " + record.status());
            }
            if (record.departureDate() != null && record.arrivalDate() != null
                    && record.arrivalDate().isBefore(record.departureDate())) {
                problems.add("arrivalDate " + record.arrivalDate() + " is before departureDate " + record.departureDate());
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

    private Optional<PortView> port(String unlocode, String role, List<String> unknown) {
        if (unlocode == null) {
            return Optional.empty();
        }
        Optional<PortView> port = ports.findByUnlocode(unlocode);
        if (port.isEmpty()) {
            unknown.add(role + " " + unlocode);
        }
        return port;
    }

    private static boolean isStatus(String status) {
        for (VoyageStatus value : VoyageStatus.values()) {
            if (value.name().equals(status)) {
                return true;
            }
        }
        return false;
    }

    private static IngestOutcome voyageNoTaken(String voyageNo, String owner) {
        return rejected(RejectReason.INVALID_PAYLOAD, "voyageNo " + voyageNo + " is already used by " + owner);
    }

    private static IngestOutcome rejected(RejectReason reason, String detail) {
        return new IngestOutcome.Rejected(reason, detail);
    }
}
