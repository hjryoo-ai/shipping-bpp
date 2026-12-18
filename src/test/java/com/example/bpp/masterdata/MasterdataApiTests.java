package com.example.bpp.masterdata;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.example.bpp.shared.FxRateSetLockedException;
import com.example.bpp.shared.Money;
import com.example.bpp.shared.NotFoundException;
import com.example.bpp.shared.Period;
import com.example.bpp.shared.ValidationFailedException;
import com.example.bpp.shared.Violation;
import com.example.bpp.support.IntegrationTest;
import java.math.BigDecimal;
import java.time.Duration;
import java.util.List;
import java.util.OptionalInt;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/** The public API of the masterdata module, as other modules call it. */
@IntegrationTest
class MasterdataApiTests {

    private static final Period JAN = Period.of(2027, 1);

    @Autowired
    Vessels vessels;

    @Autowired
    Trades trades;

    @Autowired
    Ports ports;

    @Autowired
    Accounts accounts;

    @Autowired
    FxRateSets fxRateSets;

    @Autowired
    FuelPrices fuelPrices;

    @Autowired
    JdbcClient jdbc;

    @Autowired
    PlatformTransactionManager transactionManager;

    // Vessels

    @Test
    void findsAVesselByImoNumberAndId() {
        VesselView created = vessels.create(new NewVessel("9000001", "Sample Leader", 6500, Ownership.OWNED));

        assertThat(vessels.findByImoNumber("9000001")).contains(created);
        assertThat(vessels.findById(created.id())).contains(created);
        assertThat(created.capacityCeu()).isEqualTo(6500);
        assertThat(created.active()).isTrue();
        assertThat(vessels.findByImoNumber("9999999")).isEmpty();
        assertThat(vessels.findById(created.id() + 1)).isEmpty();
    }

    @Test
    void rejectsAnInvalidVesselWithEveryViolation() {
        assertThatThrownBy(() -> vessels.create(new NewVessel("12345678", " ", 0, Ownership.CHARTERED)))
                .isInstanceOfSatisfying(ValidationFailedException.class, e -> assertThat(e.errors())
                        .extracting(Violation::pointer)
                        .containsExactlyInAnyOrder("imoNumber", "name", "capacityCeu"));
    }

    @Test
    void reportsAVesselCreatedConcurrentlyWithTheSameImoNumberAsValidationFailed() throws Exception {
        // Another transaction holds an uncommitted vessel with the same IMO number: the existence check
        // cannot see it, the insert waits on the unique index and then fails on uq_vessel_imo.
        ValidationFailedException failure = raceOnUniqueKey(
                "insert into vessel (imo_number, name, capacity_ceu, ownership) values ('9000001', 'First', 100, 'OWNED')",
                () -> vessels.create(new NewVessel("9000001", "Second", 200, Ownership.OWNED)));

        assertThat(failure.errors()).containsExactly(
                Violation.at("imoNumber", "A vessel with IMO number 9000001 already exists"));
        assertThat(jdbc.sql("select name from vessel").query(String.class).list()).containsExactly("First");
    }

    // Trades

    @Test
    void findsATradeByCodeAndId() {
        TradeView euro = trades.create(new NewTrade("KR-EU", "Korea - Europe", "Far East", "North Europe", 70));
        TradeView open = trades.create(new NewTrade("KR-NA", "Korea - North America", "Far East", "North America", null));

        assertThat(trades.findByCode("KR-EU")).contains(euro);
        assertThat(trades.findById(open.id())).contains(open);
        assertThat(euro.roundVoyageDaysIfKnown()).isEqualTo(OptionalInt.of(70));
        assertThat(open.roundVoyageDaysIfKnown()).isEmpty();
        assertThat(trades.list()).extracting(TradeView::code).containsExactly("KR-EU", "KR-NA");
        assertThat(trades.findByCode("XX")).isEmpty();
    }

    @Test
    void reportsATradeCreatedConcurrentlyWithTheSameCodeAsValidationFailed() throws Exception {
        ValidationFailedException failure = raceOnUniqueKey(
                "insert into trade (code, name, origin_region, destination_region) values ('KR-EU', 'First', 'A', 'B')",
                () -> trades.create(new NewTrade("KR-EU", "Second", "A", "B", null)));

        assertThat(failure.errors()).extracting(Violation::pointer).containsExactly("code");
    }

    // Ports

    @Test
    void findsAPortByUnlocodeAndId() {
        long id = jdbc.sql("insert into port (unlocode, name) values ('KRPTK', 'Sample Port') returning id")
                .query(Long.class).single();

        PortView port = new PortView(id, "KRPTK", "Sample Port");
        assertThat(ports.findByUnlocode("KRPTK")).contains(port);
        assertThat(ports.findById(id)).contains(port);
        assertThat(ports.findByUnlocode("DEBRV")).isEmpty();
    }

    @Test
    void findsPortsByIdsInOneCall() {
        long first = jdbc.sql("insert into port (unlocode, name) values ('KRPTK', 'Sample Port') returning id")
                .query(Long.class).single();
        long second = jdbc.sql("insert into port (unlocode, name) values ('DEBRV', 'Other Port') returning id")
                .query(Long.class).single();

        assertThat(ports.findByIds(List.of(first, second, 999_999L))).containsExactlyInAnyOrder(
                new PortView(first, "KRPTK", "Sample Port"), new PortView(second, "DEBRV", "Other Port"));
        assertThat(ports.findByIds(List.of())).isEmpty();
    }

    @Test
    void createsPortsAndListsThemByUnlocode() {
        PortView bremerhaven = ports.create(new NewPort("DEBRV", "Other Port"));
        PortView pyeongtaek = ports.create(new NewPort("KRPTK", "Sample Port"));

        assertThat(ports.list()).containsExactly(bremerhaven, pyeongtaek);
        assertThat(ports.findByUnlocode("KRPTK")).contains(pyeongtaek);
        assertThat(ports.findById(bremerhaven.id())).contains(bremerhaven);
    }

    @Test
    void rejectsAnInvalidPortWithEveryViolation() {
        assertThatThrownBy(() -> ports.create(new NewPort("kr1", " ")))
                .isInstanceOfSatisfying(ValidationFailedException.class, e -> assertThat(e.errors())
                        .extracting(Violation::pointer)
                        .containsExactlyInAnyOrder("unlocode", "name"));
        assertThat(ports.list()).isEmpty();
    }

    @Test
    void reportsAPortCreatedConcurrentlyWithTheSameUnlocodeAsValidationFailed() throws Exception {
        ValidationFailedException failure = raceOnUniqueKey(
                "insert into port (unlocode, name) values ('KRPTK', 'First')",
                () -> ports.create(new NewPort("KRPTK", "Second")));

        assertThat(failure.errors()).containsExactly(
                Violation.at("unlocode", "A port with UN/LOCODE KRPTK already exists"));
        assertThat(jdbc.sql("select name from port").query(String.class).list()).containsExactly("First");
    }

    // Accounts

    @Test
    void listsTheTenFixedAccountsWithTheirClassification() {
        List<AccountView> all = accounts.list();

        assertThat(all).extracting(AccountView::code).containsExactly(
                "VOL_CEU", "CAP_CEU", "DAYS_VOYAGE", "REV_FREIGHT", "REV_OTHER",
                "COST_BUNKER", "COST_PORT", "COST_CANAL", "COST_CARGO", "COST_CHARTER");
        assertThat(all).filteredOn(AccountView::isMoney).hasSize(7);
        assertThat(all).filteredOn(AccountView::isRevenue).extracting(AccountView::code)
                .containsExactly("REV_FREIGHT", "REV_OTHER");
        assertThat(all).filteredOn(account -> account.costClass() == CostClass.VOYAGE).extracting(AccountView::code)
                .containsExactly("COST_BUNKER", "COST_PORT", "COST_CANAL", "COST_CARGO");

        AccountView charter = accounts.findByCode("COST_CHARTER").orElseThrow();
        assertThat(charter.type()).isEqualTo(AccountType.COST);
        assertThat(charter.unit()).isEqualTo(AccountUnit.MONEY);
        assertThat(charter.costClass()).isEqualTo(CostClass.VESSEL);
        assertThat(accounts.findById(charter.id())).contains(charter);

        AccountView volume = accounts.findByCode("VOL_CEU").orElseThrow();
        assertThat(volume.unit()).isEqualTo(AccountUnit.CEU);
        assertThat(volume.costClass()).isNull();
        assertThat(volume.isMoney()).isFalse();
        assertThat(accounts.findByCode("UNKNOWN")).isEmpty();
    }

    // FX rate sets

    @Test
    void findsASetByCodeAndItsRates() {
        FxRateSetView set = fxRateSets.create(new NewFxRateSet("FY2027-BUDGET", null));
        fxRateSets.putRates(set.id(), List.of(
                new FxRateView(JAN, "KRW", new BigDecimal("0.0007")),
                new FxRateView(JAN, "EUR", new BigDecimal("1.1"))));

        assertThat(fxRateSets.findByCode("FY2027-BUDGET")).contains(set);
        assertThat(fxRateSets.findById(set.id())).contains(set);
        assertThat(fxRateSets.findRate(set.id(), JAN, "EUR")).hasValueSatisfying(
                rate -> assertThat(rate).isEqualByComparingTo("1.1"));
        assertThat(fxRateSets.findRate(set.id(), JAN, "JPY")).isEmpty();
        assertThat(fxRateSets.findRate(set.id(), JAN.next(), "EUR")).isEmpty();
        assertThat(fxRateSets.listRates(set.id())).extracting(FxRateView::currency).containsExactly("EUR", "KRW");
        assertThat(fxRateSets.listRates(set.id()).getFirst().rateToUsd().toPlainString()).isEqualTo("1.10000000");
    }

    @Test
    void answersNotFoundForTheRatesOfAnUnknownSet() {
        assertThatThrownBy(() -> fxRateSets.listRates(42)).isInstanceOf(NotFoundException.class);
        assertThatThrownBy(() -> fxRateSets.putRates(42, List.of(new FxRateView(JAN, "EUR", BigDecimal.ONE))))
                .isInstanceOf(NotFoundException.class);
        assertThatThrownBy(() -> fxRateSets.lock(42)).isInstanceOf(NotFoundException.class);
        assertThat(fxRateSets.findRate(42, JAN, "EUR")).isEmpty();
    }

    @Test
    void rejectsARateWithMoreDecimalsThanStored() {
        FxRateSetView set = fxRateSets.create(new NewFxRateSet("FY2027-BUDGET", null));

        assertThatThrownBy(() -> fxRateSets.putRates(set.id(), List.of(
                        new FxRateView(JAN, "EUR", new BigDecimal("1.123456789")),
                        new FxRateView(JAN, "KRW", new BigDecimal("123456789012")))))
                .isInstanceOfSatisfying(ValidationFailedException.class, e -> assertThat(e.errors())
                        .extracting(Violation::pointer)
                        .containsExactly("[0].rateToUsd", "[1].rateToUsd"));
    }

    @Test
    @DisplayName("INV-M1 잠긴 환율표에 환율을 쓰면 FxRateSetLockedException이고 아무것도 바뀌지 않는다")
    void rejectsRatesOfALockedSet() {
        FxRateSetView set = fxRateSets.create(new NewFxRateSet("FY2027-BUDGET", null));
        fxRateSets.putRates(set.id(), List.of(new FxRateView(JAN, "EUR", new BigDecimal("1.1"))));
        fxRateSets.lock(set.id());

        assertThatThrownBy(() -> fxRateSets.putRates(set.id(), List.of(new FxRateView(JAN, "EUR", new BigDecimal("1.2")))))
                .isInstanceOf(FxRateSetLockedException.class)
                .hasMessage("FX rate set FY2027-BUDGET is locked");
        assertThat(fxRateSets.findRate(set.id(), JAN, "EUR")).hasValueSatisfying(
                rate -> assertThat(rate).isEqualByComparingTo("1.1"));
        assertThat(fxRateSets.findById(set.id()).orElseThrow().locked()).isTrue();
    }

    @Test
    void lockingALockedSetDoesNothing() {
        FxRateSetView set = fxRateSets.create(new NewFxRateSet("FY2027-BUDGET", null));

        fxRateSets.lock(set.id());
        fxRateSets.lock(set.id());

        assertThat(fxRateSets.findById(set.id()).orElseThrow().locked()).isTrue();
    }

    @Test
    void lockJoinsTheCallersTransaction() {
        FxRateSetView set = fxRateSets.create(new NewFxRateSet("FY2027-BUDGET", null));
        TransactionTemplate transaction = new TransactionTemplate(transactionManager);

        transaction.executeWithoutResult(status -> {
            fxRateSets.lock(set.id());
            assertThat(fxRateSets.findById(set.id()).orElseThrow().locked()).isTrue();
            status.setRollbackOnly();
        });
        assertThat(fxRateSets.findById(set.id()).orElseThrow().locked())
                .as("rolled back with the caller")
                .isFalse();

        transaction.executeWithoutResult(status -> fxRateSets.lock(set.id()));
        assertThat(fxRateSets.findById(set.id()).orElseThrow().locked()).isTrue();
    }

    @Test
    void lockFailsLoudlyInAReadOnlyTransaction() {
        FxRateSetView set = fxRateSets.create(new NewFxRateSet("FY2027-BUDGET", null));
        TransactionTemplate readOnly = new TransactionTemplate(transactionManager);
        readOnly.setReadOnly(true);

        assertThatThrownBy(() -> readOnly.executeWithoutResult(status -> fxRateSets.lock(set.id())))
                .isInstanceOf(RuntimeException.class);
        assertThat(fxRateSets.findById(set.id()).orElseThrow().locked()).isFalse();
    }

    @Test
    @DisplayName("INV-M1 잠그는 트랜잭션이 끝날 때까지 환율 변경은 기다렸다가 거부된다")
    void aRateChangeWaitsForAConcurrentLockAndIsThenRejected() throws Exception {
        FxRateSetView set = fxRateSets.create(new NewFxRateSet("FY2027-BUDGET", null));
        fxRateSets.putRates(set.id(), List.of(new FxRateView(JAN, "EUR", new BigDecimal("1.1"))));
        CountDownLatch locked = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);

        try (ExecutorService executor = Executors.newVirtualThreadPerTaskExecutor()) {
            Future<?> confirming = executor.submit(() -> new TransactionTemplate(transactionManager)
                    .executeWithoutResult(status -> {
                        fxRateSets.lock(set.id());
                        locked.countDown();
                        await(release);
                    }));
            assertThat(locked.await(10, TimeUnit.SECONDS)).isTrue();

            Future<?> writing = executor.submit(() -> fxRateSets.putRates(
                    set.id(), List.of(new FxRateView(JAN, "EUR", new BigDecimal("1.2")))));
            awaitBlockedOnALock();
            release.countDown();

            confirming.get(10, TimeUnit.SECONDS);
            assertThatThrownBy(() -> writing.get(10, TimeUnit.SECONDS))
                    .hasCauseInstanceOf(FxRateSetLockedException.class);
        }
        assertThat(fxRateSets.findRate(set.id(), JAN, "EUR")).hasValueSatisfying(
                rate -> assertThat(rate).isEqualByComparingTo("1.1"));
    }

    // Fuel prices

    @Test
    void findsTheFuelPriceOfAMonthAndGrade() {
        fuelPrices.put(List.of(
                new FuelPriceView(JAN, FuelGrade.VLSFO, Money.usd("620")),
                new FuelPriceView(JAN, FuelGrade.HFO, Money.usd("480.5"))));

        assertThat(fuelPrices.find(JAN, FuelGrade.VLSFO)).hasValueSatisfying(
                price -> assertThat(price.priceUsdPerTon().amount().toPlainString()).isEqualTo("620.00"));
        assertThat(fuelPrices.find(JAN, FuelGrade.LNG)).isEmpty();
        assertThat(fuelPrices.find(JAN.next(), FuelGrade.VLSFO)).isEmpty();
        assertThat(fuelPrices.list(JAN)).extracting(FuelPriceView::fuelGrade)
                .containsExactly(FuelGrade.HFO, FuelGrade.VLSFO);
    }

    // helpers

    /**
     * Runs {@code create} while another transaction holds an uncommitted row with the same unique key,
     * then commits that row. Returns what {@code create} threw.
     */
    private ValidationFailedException raceOnUniqueKey(String conflictingInsert, Runnable create) throws Exception {
        CountDownLatch inserted = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        try (ExecutorService executor = Executors.newVirtualThreadPerTaskExecutor()) {
            Future<?> first = executor.submit(() -> new TransactionTemplate(transactionManager)
                    .executeWithoutResult(status -> {
                        jdbc.sql(conflictingInsert).update();
                        inserted.countDown();
                        await(release);
                    }));
            assertThat(inserted.await(10, TimeUnit.SECONDS)).isTrue();

            Future<?> second = executor.submit(create);
            awaitBlockedOnALock();
            release.countDown();
            first.get(10, TimeUnit.SECONDS);

            try {
                second.get(10, TimeUnit.SECONDS);
            } catch (java.util.concurrent.ExecutionException e) {
                assertThat(e.getCause()).isInstanceOf(ValidationFailedException.class);
                return (ValidationFailedException) e.getCause();
            }
            throw new AssertionError("create succeeded despite the duplicate key");
        }
    }

    private void awaitBlockedOnALock() throws InterruptedException {
        long deadline = System.nanoTime() + Duration.ofSeconds(10).toNanos();
        while (jdbc.sql("""
                        select count(*) from pg_stat_activity
                        where datname = current_database() and wait_event_type = 'Lock'
                        """).query(Long.class).single() == 0) {
            if (System.nanoTime() - deadline > 0) {
                throw new AssertionError("No session started waiting on a lock");
            }
            Thread.sleep(10);
        }
    }

    private static void await(CountDownLatch latch) {
        try {
            if (!latch.await(10, TimeUnit.SECONDS)) {
                throw new AssertionError("Not released in time");
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new AssertionError(e);
        }
    }
}
