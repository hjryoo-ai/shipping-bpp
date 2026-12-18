package com.example.bpp.planning.internal.domain;

import com.example.bpp.masterdata.AccountView;
import com.example.bpp.masterdata.Accounts;
import com.example.bpp.masterdata.FxRateSets;
import com.example.bpp.masterdata.FxRateView;
import com.example.bpp.masterdata.TradeView;
import com.example.bpp.masterdata.Trades;
import com.example.bpp.planning.NewPlanVersion;
import com.example.bpp.planning.PlanCapacity;
import com.example.bpp.planning.PlanLineInput;
import com.example.bpp.planning.PlanLineView;
import com.example.bpp.planning.PlanVersionCopyParticipant;
import com.example.bpp.planning.PlanVersionStatus;
import com.example.bpp.planning.PlanVersionView;
import com.example.bpp.planning.PlanVersions;
import com.example.bpp.planning.internal.persistence.PlanLineRepository;
import com.example.bpp.planning.internal.persistence.PlanVersionRepository;
import com.example.bpp.platform.AuditLog;
import com.example.bpp.platform.BppProperties;
import com.example.bpp.shared.LineValue;
import com.example.bpp.shared.Money;
import com.example.bpp.shared.NotFoundException;
import com.example.bpp.shared.Period;
import com.example.bpp.shared.PlanVersionNotConfirmableException;
import com.example.bpp.shared.PlanVersionNotDraftException;
import com.example.bpp.shared.ValidationFailedException;
import com.example.bpp.shared.Violation;
import java.time.Clock;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.Function;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@Transactional(readOnly = true)
class PlanVersionService implements PlanVersions {

    private static final Pattern CODE = Pattern.compile("^[A-Z0-9-]{3,40}$");
    private static final String VOLUME = "VOL_CEU";
    private static final String CAPACITY = "CAP_CEU";
    private static final String ENTITY_TYPE = "plan_version";

    private final PlanVersionRepository versions;
    private final PlanLineRepository lines;
    private final PlanLineWriter writer;
    private final Trades trades;
    private final Accounts accounts;
    private final FxRateSets fxRateSets;
    private final AuditLog auditLog;
    private final BppProperties properties;
    private final ObjectProvider<PlanVersionCopyParticipant> copyParticipants;
    private final Clock clock;

    PlanVersionService(PlanVersionRepository versions, PlanLineRepository lines, PlanLineWriter writer, Trades trades,
            Accounts accounts, FxRateSets fxRateSets, AuditLog auditLog, BppProperties properties,
            ObjectProvider<PlanVersionCopyParticipant> copyParticipants, Clock clock) {
        this.versions = versions;
        this.lines = lines;
        this.writer = writer;
        this.trades = trades;
        this.accounts = accounts;
        this.fxRateSets = fxRateSets;
        this.auditLog = auditLog;
        this.properties = properties;
        this.copyParticipants = copyParticipants;
        this.clock = clock;
    }

    @Override
    public List<PlanVersionView> list(Integer fiscalYear, PlanVersionStatus status) {
        List<PlanVersion> found;
        if (fiscalYear == null && status == null) {
            found = versions.findAllByOrderByCreatedAtDescIdDesc();
        } else if (status == null) {
            found = versions.findByFiscalYearOrderByCreatedAtDescIdDesc(fiscalYear);
        } else if (fiscalYear == null) {
            found = versions.findByStatusOrderByCreatedAtDescIdDesc(status);
        } else {
            found = versions.findByFiscalYearAndStatusOrderByCreatedAtDescIdDesc(fiscalYear, status);
        }
        return found.stream().map(PlanVersion::toView).toList();
    }

    @Override
    public Optional<PlanVersionView> findById(long planVersionId) {
        return versions.findById(planVersionId).map(PlanVersion::toView);
    }

    @Override
    @Transactional
    public PlanVersionView create(NewPlanVersion request, String actor) {
        Checks checks = new Checks();
        if (request.code() == null) {
            checks.add("code", "is required");
        } else {
            checks.require(CODE.matcher(request.code()).matches(), "code", "must match ^[A-Z0-9-]{3,40}$");
        }
        checks.require(request.type() != null, "type", "is required");
        if (request.fiscalYear() == null) {
            checks.add("fiscalYear", "is required");
        } else {
            checks.require(request.fiscalYear() >= 2000 && request.fiscalYear() <= 2100,
                    "fiscalYear", "must be between 2000 and 2100");
        }
        checks.require(request.description() == null || request.description().length() <= 200,
                "description", "must be at most 200 characters");
        PlanVersion base = null;
        if (request.baseVersionId() != null) {
            // Share lock until commit: the base cannot be deleted under the copy, and a deletion that
            // committed first leaves no row to read (docs/02-domain-model.md section 3).
            base = versions.findByIdForShare(request.baseVersionId()).orElse(null);
            if (base == null) {
                checks.add("baseVersionId", "Plan version " + request.baseVersionId() + " does not exist");
            } else if (request.fiscalYear() != null && base.fiscalYear() != request.fiscalYear()) {
                // INV-P2 and INV-P8: every copied line must stay inside the new version's fiscal year.
                checks.add("fiscalYear", "must equal the fiscal year " + base.fiscalYear()
                        + " of base version " + base.code());
            }
        }
        if (request.fxRateSetId() != null) {
            checks.require(fxRateSets.findById(request.fxRateSetId()).isPresent(),
                    "fxRateSetId", "FX rate set " + request.fxRateSetId() + " does not exist");
        } else if (request.baseVersionId() == null) {
            checks.add("fxRateSetId", "is required unless baseVersionId is given");
        }
        checks.throwIfAny();
        if (versions.existsByCode(request.code())) {
            throw duplicate(request.code());
        }
        long fxRateSetId = request.fxRateSetId() != null ? request.fxRateSetId() : base.fxRateSetId();
        PlanVersion created;
        try {
            created = versions.saveAndFlush(new PlanVersion(request.code(), request.type(), request.fiscalYear(),
                    request.baseVersionId(), fxRateSetId, request.description(), actor, clock.instant()));
        } catch (DataIntegrityViolationException e) {
            if (UniqueViolations.violates(e, "uq_plan_version_code")) {
                throw duplicate(request.code());
            }
            throw e;
        }
        if (base != null) {
            copyContents(base, created, actor);
        }
        return created.toView();
    }

    /**
     * Everything a copy takes from its base version (INV-P8): the lines, then the data of every
     * {@link PlanVersionCopyParticipant} (the deployment plan), all in this transaction.
     */
    private void copyContents(PlanVersion base, PlanVersion copy, String actor) {
        writer.copy(base.getId(), copy.getId(), actor);
        copyParticipants.orderedStream()
                .forEach(participant -> participant.copyVersion(base.getId(), copy.getId(), actor));
    }

    @Override
    @Transactional
    public void delete(long planVersionId, String actor) {
        PlanVersion version = lockDraftVersion(planVersionId);
        List<String> copies = versions.findCodesByBaseVersionId(planVersionId);
        if (!copies.isEmpty()) {
            throw ValidationFailedException.at("planVersionId", "Plan version " + version.code()
                    + " is the base of " + String.join(", ", copies) + " and cannot be deleted");
        }
        versions.delete(version);
        versions.flush();
        auditLog.record(actor, "PLAN_VERSION_DELETED", ENTITY_TYPE, String.valueOf(planVersionId),
                Map.of("code", version.code()));
    }

    @Override
    public List<PlanLineView> listLines(long planVersionId, Period period, String tradeCode) {
        if (!versions.existsById(planVersionId)) {
            throw notFound(planVersionId);
        }
        Map<Long, TradeView> tradesById = trades.list().stream()
                .collect(Collectors.toMap(TradeView::id, Function.identity()));
        Map<Long, AccountView> accountsById = accountsById();
        List<PlanLine> found;
        if (tradeCode != null) {
            Optional<TradeView> trade = trades.findByCode(tradeCode);
            if (trade.isEmpty()) {
                return List.of();
            }
            long tradeId = trade.get().id();
            found = period == null
                    ? lines.findByPlanVersionIdAndTradeId(planVersionId, tradeId)
                    : lines.findByPlanVersionIdAndPeriodAndTradeId(planVersionId, period, tradeId);
        } else {
            found = period == null
                    ? lines.findByPlanVersionId(planVersionId)
                    : lines.findByPlanVersionIdAndPeriod(planVersionId, period);
        }
        return toViews(found, tradesById, accountsById);
    }

    @Override
    @Transactional
    public void putLines(long planVersionId, List<PlanLineInput> input, String actor) {
        PlanVersion version = lockDraftVersion(planVersionId);
        Map<String, TradeView> tradesByCode = trades.list().stream()
                .collect(Collectors.toMap(TradeView::code, Function.identity()));
        Map<String, AccountView> accountsByCode = accounts.list().stream()
                .collect(Collectors.toMap(AccountView::code, Function.identity()));
        List<LineChange> changes = PlanLineChecks.check(input, version.fiscalYear(),
                properties.plan().maxLinesPerRequest(), tradesByCode, accountsByCode);
        writer.apply(planVersionId, changes, actor);
    }

    @Override
    @Transactional
    public PlanVersionView lockDraft(long planVersionId) {
        return lockDraftVersion(planVersionId).toView();
    }

    @Override
    @Transactional
    public void rewriteCapacity(long planVersionId, List<PlanCapacity> capacities, String actor) {
        PlanVersion version = lockDraftVersion(planVersionId);
        if (capacities.isEmpty()) {
            return;
        }
        long capacityAccountId = accounts.findByCode(CAPACITY)
                .orElseThrow(() -> new IllegalStateException("Account " + CAPACITY + " does not exist"))
                .id();
        Set<Long> tradeIds = trades.list().stream().map(TradeView::id).collect(Collectors.toSet());
        Set<String> keys = new HashSet<>();
        List<LineChange> changes = new ArrayList<>(capacities.size());
        for (PlanCapacity capacity : capacities) {
            String key = capacity.period() + "/" + capacity.tradeId();
            if (capacity.period().year() != version.fiscalYear()) {
                throw new IllegalArgumentException("CAP_CEU of " + key + " is outside fiscal year " + version.fiscalYear());
            }
            if (!tradeIds.contains(capacity.tradeId())) {
                throw new IllegalArgumentException("CAP_CEU of " + key + " names an unknown trade");
            }
            if (capacity.capacityCeu().signum() < 0 || !Checks.fits(capacity.capacityCeu(), 19, 4)) {
                throw new IllegalArgumentException("CAP_CEU of " + key + " must be zero or more and fit numeric(19,4)");
            }
            if (!keys.add(key)) {
                throw new IllegalArgumentException("CAP_CEU of " + key + " is given twice");
            }
            changes.add(new LineChange.Put(capacity.period(), capacity.tradeId(), capacityAccountId,
                    new LineValue.Quantity(capacity.capacityCeu())));
        }
        writer.apply(planVersionId, changes, actor);
    }

    @Override
    @Transactional
    public PlanVersionView confirm(long planVersionId, String actor) {
        PlanVersion version = lockDraftVersion(planVersionId);
        // INV-P7 first: from here on no rate of the set can change, so the INV-P6 check below stays true.
        // A failed check rolls the lock back with everything else.
        fxRateSets.lock(version.fxRateSetId());
        List<Violation> violations = confirmationViolations(version);
        if (!violations.isEmpty()) {
            throw new PlanVersionNotConfirmableException(violations);
        }
        version.confirm(actor, clock.instant());
        versions.flush();
        auditLog.record(actor, "PLAN_VERSION_CONFIRMED", ENTITY_TYPE, String.valueOf(planVersionId),
                Map.of("code", version.code(), "fxRateSetId", version.fxRateSetId()));
        return version.toView();
    }

    /** INV-P6: every violated condition, in condition order, each in line order. */
    private List<Violation> confirmationViolations(PlanVersion version) {
        Map<Long, TradeView> tradesById = trades.list().stream()
                .collect(Collectors.toMap(TradeView::id, Function.identity()));
        List<PlanLineView> all = toViews(lines.findByPlanVersionId(version.getId()), tradesById, accountsById());
        List<Violation> violations = new ArrayList<>();
        if (all.isEmpty()) {
            violations.add(Violation.at("lines", "The plan version has no lines"));
        }
        Set<String> rates = new HashSet<>();
        for (FxRateView rate : fxRateSets.listRates(version.fxRateSetId())) {
            rates.add(rate.period() + " " + rate.currency());
        }
        for (PlanLineView line : all) {
            if (line.value() instanceof LineValue.Amount(Money money) && !money.isUsd()
                    && !rates.contains(line.period() + " " + money.currencyCode())) {
                violations.add(Violation.at(pointer(line),
                        "No FX rate for " + money.currencyCode() + " in " + line.period()));
            }
        }
        Set<String> withCapacity = new HashSet<>();
        for (PlanLineView line : all) {
            if (line.accountCode().equals(CAPACITY)) {
                withCapacity.add(line.period() + "/" + line.tradeCode());
            }
        }
        for (PlanLineView line : all) {
            if (line.accountCode().equals(VOLUME) && !withCapacity.contains(line.period() + "/" + line.tradeCode())) {
                violations.add(Violation.at(pointer(line),
                        "No " + CAPACITY + " for " + line.tradeCode() + " in " + line.period() + ", which has " + VOLUME));
            }
        }
        return violations;
    }

    /** {@code lines[2027-01/KR-EU/COST_PORT]}, as in {@code docs/04-api.md} section 4. */
    private static String pointer(PlanLineView line) {
        return "lines[" + line.period() + "/" + line.tradeCode() + "/" + line.accountCode() + "]";
    }

    /** Loads the version with its row lock and refuses a confirmed one (INV-P1). */
    private PlanVersion lockDraftVersion(long planVersionId) {
        PlanVersion version = versions.findByIdForUpdate(planVersionId).orElseThrow(() -> notFound(planVersionId));
        if (!version.isDraft()) {
            throw new PlanVersionNotDraftException("Plan version " + version.code()
                    + " is CONFIRMED. Copy it to a new version to make changes.");
        }
        return version;
    }

    private Map<Long, AccountView> accountsById() {
        Map<Long, AccountView> byId = new LinkedHashMap<>();
        for (AccountView account : accounts.list()) {
            byId.put(account.id(), account);
        }
        return byId;
    }

    /** Ordered by period, trade code and account sort order. */
    private static List<PlanLineView> toViews(
            List<PlanLine> found, Map<Long, TradeView> tradesById, Map<Long, AccountView> accountsById) {
        return found.stream()
                .map(line -> toView(line, tradesById.get(line.tradeId()), accountsById.get(line.accountId())))
                .sorted(Comparator.comparing(PlanLineView::period)
                        .thenComparing(PlanLineView::tradeCode)
                        .thenComparingInt(view -> accountsById.get(view.accountId()).sortOrder()))
                .toList();
    }

    private static PlanLineView toView(PlanLine line, TradeView trade, AccountView account) {
        LineValue value = account.isMoney()
                ? new LineValue.Amount(Money.of(line.value(), line.currency()))
                : new LineValue.Quantity(line.value());
        return new PlanLineView(line.period(), trade.id(), trade.code(), account.id(), account.code(), value);
    }

    private static NotFoundException notFound(long planVersionId) {
        return new NotFoundException("Plan version", planVersionId);
    }

    private static ValidationFailedException duplicate(String code) {
        return ValidationFailedException.at("code", "A plan version with code " + code + " already exists");
    }
}
