package com.example.bpp.planning;

import static com.example.bpp.planning.PlanningTestData.amount;
import static com.example.bpp.planning.PlanningTestData.quantity;
import static com.example.bpp.planning.PlanningTestData.rate;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.example.bpp.masterdata.FxRateSets;
import com.example.bpp.masterdata.Trades;
import com.example.bpp.shared.FxRateSetLockedException;
import com.example.bpp.shared.LineValue;
import com.example.bpp.shared.Money;
import com.example.bpp.shared.NotFoundException;
import com.example.bpp.shared.Period;
import com.example.bpp.shared.PlanVersionNotConfirmableException;
import com.example.bpp.shared.PlanVersionNotDraftException;
import com.example.bpp.support.IntegrationTest;
import java.math.BigDecimal;
import java.sql.SQLException;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.support.TransactionTemplate;

/** The public API of the planning module as other modules call it, and the database guards behind it. */
@IntegrationTest
class PlanVersionsApiTests {

    private static final String CHECK_VIOLATION = "23514";

    @Autowired
    PlanVersions planVersions;

    @Autowired
    Trades trades;

    @Autowired
    FxRateSets fxRateSets;

    @Autowired
    JdbcClient jdbc;

    @Autowired
    TransactionTemplate transactions;

    PlanningTestData data;
    long rates;
    long version;

    @BeforeEach
    void createDraftVersion() {
        data = new PlanningTestData(trades, fxRateSets, planVersions, jdbc);
        data.trades();
        rates = data.budgetRates();
        version = data.draft("FY2027-BUDGET-V1", rates);
    }

    @Test
    void findsAVersionWithWhatMonthEndCloseNeeds() {
        PlanVersionView found = planVersions.findById(version).orElseThrow();

        assertThat(found.code()).isEqualTo("FY2027-BUDGET-V1");
        assertThat(found.status()).isEqualTo(PlanVersionStatus.DRAFT);
        assertThat(found.isDraft()).isTrue();
        assertThat(found.fiscalYear()).isEqualTo(2027);
        assertThat(found.fxRateSetId()).isEqualTo(rates);
        assertThat(planVersions.findById(version + 1)).isEmpty();
    }

    @Test
    void listsLinesAsTypedValuesInTheirOwnCurrency() {
        data.lines(version,
                amount("2027-01", "KR-EU", "COST_PORT", "400000", "EUR"),
                quantity("2027-01", "KR-EU", "VOL_CEU", "12000.25"));

        List<PlanLineView> lines = planVersions.listLines(version, Period.of(2027, 1), "KR-EU");

        assertThat(lines).extracting(PlanLineView::accountCode).containsExactly("VOL_CEU", "COST_PORT");
        assertThat(lines.get(0).value()).isInstanceOfSatisfying(LineValue.Quantity.class,
                quantity -> assertThat(quantity.number().toPlainString()).isEqualTo("12000.2500"));
        assertThat(lines.get(1).value()).isInstanceOfSatisfying(LineValue.Amount.class,
                amount -> assertThat(amount.money()).isEqualTo(Money.of("400000.00", "EUR")));
        assertThat(lines.get(0).tradeId()).isEqualTo(trades.findByCode("KR-EU").orElseThrow().id());
        assertThatThrownBy(() -> planVersions.listLines(version + 1, null, null)).isInstanceOf(NotFoundException.class);
    }

    @Test
    void joinsTheCallersTransaction() {
        transactions.executeWithoutResult(status -> {
            data.lines(version, quantity("2027-01", "KR-EU", "VOL_CEU", "12000"));
            assertThat(planVersions.listLines(version, null, null)).hasSize(1);
            status.setRollbackOnly();
        });

        assertThat(data.count("plan_line")).isZero();
    }

    @Test
    @DisplayName("INV-P1 확정된 버전의 수치 변경, 삭제, 다시 확정을 애플리케이션이 먼저 막는다")
    void refusesEveryChangeToAConfirmedVersion() {
        confirmableLines();
        data.confirm(version);

        assertThatThrownBy(() -> data.lines(version, quantity("2027-01", "KR-EU", "VOL_CEU", "1")))
                .isInstanceOf(PlanVersionNotDraftException.class);
        assertThatThrownBy(() -> planVersions.delete(version, "alice")).isInstanceOf(PlanVersionNotDraftException.class);
        assertThatThrownBy(() -> planVersions.confirm(version, "alice")).isInstanceOf(PlanVersionNotDraftException.class);
        assertThat(data.storedLines(version)).hasSize(3);
    }

    @Test
    @DisplayName("INV-P1 DB 트리거가 확정된 버전의 수치 변경을 막는다(SQLSTATE 23514)")
    void triggerRefusesLineChangesOfAConfirmedVersion() {
        confirmableLines();
        data.confirm(version);
        List<String> before = data.storedLines(version);

        assertCheckViolation(() -> jdbc.sql("update plan_line set value = value + 1 where plan_version_id = :id")
                .param("id", version).update());
        assertCheckViolation(() -> jdbc.sql("delete from plan_line where plan_version_id = :id")
                .param("id", version).update());
        assertCheckViolation(() -> jdbc.sql("""
                        insert into plan_line (plan_version_id, period, trade_id, account_id, value, currency, updated_by)
                        select :id, date '2027-02-01', t.id, a.id, 1, null, 'sql'
                        from trade t, account a where t.code = 'KR-EU' and a.code = 'VOL_CEU'
                        """)
                .param("id", version).update());

        assertThat(data.storedLines(version)).isEqualTo(before);
    }

    @Test
    @DisplayName("INV-P1 DB 트리거가 확정된 버전 자체의 수정과 삭제를 막는다(SQLSTATE 23514)")
    void triggerRefusesChangesAndDeletionOfAConfirmedVersion() {
        confirmableLines();
        data.confirm(version);

        assertCheckViolation(() -> jdbc.sql("update plan_version set description = 'changed' where id = :id")
                .param("id", version).update());
        assertCheckViolation(() -> jdbc.sql("update plan_version set status = 'DRAFT', confirmed_by = null, confirmed_at = null where id = :id")
                .param("id", version).update());
        assertCheckViolation(() -> jdbc.sql("delete from plan_version where id = :id").param("id", version).update());

        assertThat(data.status(version)).isEqualTo("CONFIRMED");
        assertThat(jdbc.sql("select description is null from plan_version where id = :id").param("id", version)
                        .query(Boolean.class).single())
                .isTrue();
        assertThat(data.storedLines(version)).hasSize(3);
    }

    @Test
    @DisplayName("INV-P1 DB 트리거는 DRAFT 버전의 수치 변경을 막지 않는다")
    void triggerLetsDraftLinesChange() {
        confirmableLines();

        int updated = jdbc.sql("update plan_line set value = value + 1 where plan_version_id = :id")
                .param("id", version).update();

        assertThat(updated).isEqualTo(3);
    }

    @Test
    @DisplayName("INV-P1 DB 트리거가 확정된 버전의 수치를 DRAFT 버전으로 옮기는 수정을 막는다(SQLSTATE 23514, V5)")
    void triggerRefusesMovingLinesOutOfAConfirmedVersion() {
        confirmableLines();
        data.confirm(version);
        long draft = data.draft("FY2027-BUDGET-V2", rates);
        List<String> before = data.storedLines(version);

        assertCheckViolation(() -> jdbc.sql("update plan_line set plan_version_id = :draft where plan_version_id = :id")
                .param("draft", draft).param("id", version).update());

        assertThat(data.storedLines(version)).isEqualTo(before).hasSize(3);
        assertThat(data.storedLines(draft)).isEmpty();
    }

    @Test
    @DisplayName("INV-P1 DB 트리거가 DRAFT 버전의 수치를 확정된 버전으로 옮기는 수정을 막는다(SQLSTATE 23514)")
    void triggerRefusesMovingLinesIntoAConfirmedVersion() {
        confirmableLines();
        data.confirm(version);
        long draft = data.draft("FY2027-BUDGET-V2", rates);
        data.lines(draft, quantity("2027-02", "KR-EU", "VOL_CEU", "500"));
        List<String> before = data.storedLines(version);

        assertCheckViolation(() -> jdbc.sql("update plan_line set plan_version_id = :id where plan_version_id = :draft")
                .param("id", version).param("draft", draft).update());

        assertThat(data.storedLines(version)).isEqualTo(before);
        assertThat(data.storedLines(draft)).hasSize(1);
    }

    @Test
    @DisplayName("INV-P1 DB 트리거는 DRAFT 버전 사이의 이동, DRAFT 수치의 삭제, 수치가 있는 DRAFT 버전의 삭제를 막지 않는다")
    void triggerLetsDraftLinesMoveAndDraftVersionsBeDeleted() {
        confirmableLines();
        long other = data.draft("FY2027-BUDGET-V2", rates);

        int moved = jdbc.sql("update plan_line set plan_version_id = :other where plan_version_id = :id "
                        + "and account_id = (select id from account where code = 'COST_PORT')")
                .param("other", other).param("id", version).update();
        int deleted = jdbc.sql("delete from plan_line where plan_version_id = :id "
                        + "and account_id = (select id from account where code = 'CAP_CEU')")
                .param("id", version).update();

        assertThat(moved).isEqualTo(1);
        assertThat(deleted).isEqualTo(1);
        assertThat(data.storedLines(version)).hasSize(1);
        assertThat(data.storedLines(other)).hasSize(1);

        // The lines go with the version through the foreign key cascade.
        planVersions.delete(other, "alice");
        planVersions.delete(version, "alice");

        assertThat(data.count("plan_line")).isZero();
        assertThat(data.count("plan_version")).isZero();
    }

    @Test
    @DisplayName("INV-P7 확정과 같은 트랜잭션에서 환율표를 잠그고, 잠긴 환율표는 바뀌지 않는다")
    void confirmationLocksTheFxRateSet() {
        confirmableLines();

        PlanVersionView confirmed = data.confirm(version);

        assertThat(confirmed.isConfirmed()).isTrue();
        assertThat(confirmed.confirmedBy()).isEqualTo(PlanningTestData.ACTOR);
        assertThat(fxRateSets.findById(rates).orElseThrow().locked()).isTrue();
        assertThatThrownBy(() -> fxRateSets.putRates(rates, List.of(rate("2027-01", "EUR", "1.2"))))
                .isInstanceOf(FxRateSetLockedException.class);
    }

    @Test
    @DisplayName("INV-P7 확정이 실패하면 환율표도 잠기지 않는다")
    void failedConfirmationLeavesTheFxRateSetUnlocked() {
        data.lines(version, amount("2027-01", "KR-EU", "COST_PORT", "1", "GBP"));

        assertThatThrownBy(() -> planVersions.confirm(version, "alice"))
                .isInstanceOf(PlanVersionNotConfirmableException.class);

        assertThat(fxRateSets.findById(rates).orElseThrow().locked()).isFalse();
        assertThat(planVersions.findById(version).orElseThrow().status()).isEqualTo(PlanVersionStatus.DRAFT);
        assertThat(data.count("audit_log")).isZero();
        fxRateSets.putRates(rates, List.of(rate("2027-01", "GBP", "1.25")));
        assertThat(planVersions.confirm(version, "alice").isConfirmed()).isTrue();
    }

    @Test
    @DisplayName("INV-P7 다른 버전과 함께 쓰는 환율표도 확정하면 잠긴다")
    void confirmationLocksASharedFxRateSet() {
        confirmableLines();
        long other = data.draft("FY2027-BUDGET-V2", rates);

        data.confirm(version);

        assertThat(data.isLocked(rates)).isTrue();
        assertThat(planVersions.findById(other).orElseThrow().isDraft()).isTrue();
    }

    @Test
    @DisplayName("INV-P8 확정된 버전을 복사하면 수치가 같은 DRAFT 버전이 생기고 원본은 그대로다")
    void copiesAConfirmedVersion() {
        confirmableLines();
        data.confirm(version);
        List<String> original = data.storedLines(version);

        PlanVersionView copy = planVersions.create(
                new NewPlanVersion("FY2027-FC-Q1", PlanVersionType.FORECAST, 2027, version, null, "Q1 forecast"), "alice");

        assertThat(copy.status()).isEqualTo(PlanVersionStatus.DRAFT);
        assertThat(copy.type()).isEqualTo(PlanVersionType.FORECAST);
        assertThat(copy.baseVersionId()).isEqualTo(version);
        assertThat(copy.fxRateSetId()).isEqualTo(rates);
        assertThat(copy.createdBy()).isEqualTo("alice");
        assertThat(copy.confirmedAt()).isNull();
        assertThat(data.storedLines(copy.id())).isEqualTo(original);
        assertThat(planVersions.listLines(copy.id(), null, null))
                .usingRecursiveFieldByFieldElementComparator()
                .isEqualTo(planVersions.listLines(version, null, null));

        // The copy is a draft of its own: it changes, the confirmed original does not.
        data.lines(copy.id(), quantity("2027-01", "KR-EU", "VOL_CEU", "13000"));
        assertThat(data.storedLines(version)).isEqualTo(original);
        assertThat(data.storedLines(copy.id())).contains("2027-01 KR-EU VOL_CEU 13000.0000");
    }

    @Test
    @DisplayName("INV-P8 DRAFT 버전도 복사할 수 있고 지정한 환율표를 고정한다")
    void copiesADraftVersionWithAnotherFxRateSet() {
        confirmableLines();
        long other = data.fxRateSet("FY2027-FC-Q1", rate("2027-01", "EUR", "1.08"));

        PlanVersionView copy = planVersions.create(
                new NewPlanVersion("FY2027-FC-Q1", PlanVersionType.FORECAST, 2027, version, other, null), "alice");

        assertThat(copy.isDraft()).isTrue();
        assertThat(copy.fxRateSetId()).isEqualTo(other);
        assertThat(data.storedLines(copy.id())).isEqualTo(data.storedLines(version)).hasSize(3);
        assertThat(planVersions.findById(version).orElseThrow().isDraft()).isTrue();
    }

    @Test
    @DisplayName("INV-P8 수치가 없는 버전의 복사본도 수치가 없다")
    void copiesAnEmptyVersion() {
        PlanVersionView copy = planVersions.create(
                new NewPlanVersion("FY2027-BUDGET-V2", PlanVersionType.BUDGET, 2027, version, null, null), "alice");

        assertThat(planVersions.listLines(copy.id(), null, null)).isEmpty();
        assertThat(copy.baseVersionId()).isEqualTo(version);
    }

    @Test
    void listsVersionsByFiscalYearAndStatus() {
        confirmableLines();
        data.confirm(version);
        long draft = data.draft("FY2027-BUDGET-V2", rates);

        assertThat(planVersions.list(2027, PlanVersionStatus.CONFIRMED)).extracting(PlanVersionView::id).containsExactly(version);
        assertThat(planVersions.list(null, PlanVersionStatus.DRAFT)).extracting(PlanVersionView::id).containsExactly(draft);
        assertThat(planVersions.list(2026, null)).isEmpty();
        assertThat(planVersions.list(null, null)).extracting(PlanVersionView::id).containsExactly(draft, version);
    }

    @Test
    void upsertsAndDeletesInOneCallAndKeepsTheOtherLines() {
        confirmableLines();

        planVersions.putLines(version, List.of(
                new PlanLineInput(Period.of(2027, 1), "KR-EU", "CAP_CEU", null, null),
                new PlanLineInput(Period.of(2027, 1), "KR-EU", "DAYS_VOYAGE", new BigDecimal("120"), null)), "alice");

        assertThat(data.storedLines(version)).containsExactly(
                "2027-01 KR-EU VOL_CEU 12000.0000",
                "2027-01 KR-EU DAYS_VOYAGE 120.0000",
                "2027-01 KR-EU COST_PORT 400000.0000 EUR");
    }

    @Test
    @DisplayName("INV-P1 lockDraft는 DRAFT 버전만 잠그고 확정된 버전과 없는 버전은 거부한다")
    void locksOnlyADraft() {
        confirmableLines();

        assertThat(transactions.execute(_ -> planVersions.lockDraft(version)).isDraft()).isTrue();
        data.confirm(version);
        assertThatThrownBy(() -> transactions.execute(_ -> planVersions.lockDraft(version)))
                .isInstanceOf(PlanVersionNotDraftException.class);
        assertThatThrownBy(() -> transactions.execute(_ -> planVersions.lockDraft(version + 99)))
                .isInstanceOf(NotFoundException.class);
    }

    @Test
    void rewritesCapacityLinesAndKeepsTheOthers() {
        confirmableLines();
        long krEu = trades.findByCode("KR-EU").orElseThrow().id();
        long krNa = trades.findByCode("KR-NA").orElseThrow().id();

        planVersions.rewriteCapacity(version, List.of(
                new PlanCapacity(Period.of(2027, 1), krEu, new BigDecimal("9000.00")),
                new PlanCapacity(Period.of(2027, 2), krNa, BigDecimal.ZERO)), "planner");

        assertThat(data.storedLines(version)).containsExactly(
                "2027-01 KR-EU VOL_CEU 12000.0000",
                "2027-01 KR-EU CAP_CEU 9000.0000",
                "2027-01 KR-EU COST_PORT 400000.0000 EUR",
                "2027-02 KR-NA CAP_CEU 0.0000");
    }

    @Test
    void refusesCapacityThatTheCallerShouldHaveCheckedAndWritesNothing() {
        confirmableLines();
        long krEu = trades.findByCode("KR-EU").orElseThrow().id();
        List<String> before = data.storedLines(version);

        assertThatThrownBy(() -> planVersions.rewriteCapacity(version, List.of(
                        new PlanCapacity(Period.of(2027, 1), krEu, BigDecimal.ONE),
                        new PlanCapacity(Period.of(2028, 1), krEu, BigDecimal.ONE)), "planner"))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> planVersions.rewriteCapacity(version, List.of(
                        new PlanCapacity(Period.of(2027, 1), krEu, new BigDecimal("-1"))), "planner"))
                .isInstanceOf(IllegalArgumentException.class);
        assertThat(data.storedLines(version)).isEqualTo(before);

        data.confirm(version);
        assertThatThrownBy(() -> planVersions.rewriteCapacity(version, List.of(
                        new PlanCapacity(Period.of(2027, 1), krEu, BigDecimal.ONE)), "planner"))
                .isInstanceOf(PlanVersionNotDraftException.class);
        assertThat(data.storedLines(version)).isEqualTo(before);
    }

    private void confirmableLines() {
        data.lines(version,
                quantity("2027-01", "KR-EU", "VOL_CEU", "12000"),
                quantity("2027-01", "KR-EU", "CAP_CEU", "15000"),
                amount("2027-01", "KR-EU", "COST_PORT", "400000", "EUR"));
    }

    /** The statement fails with SQLSTATE 23514 raised by a planning trigger. */
    private static void assertCheckViolation(Runnable statement) {
        assertThatThrownBy(statement::run).satisfies(thrown -> {
            SQLException sql = null;
            for (Throwable cause = thrown; cause != null; cause = cause.getCause()) {
                if (cause instanceof SQLException found) {
                    sql = found;
                }
            }
            assertThat(sql != null).as("SQLException in the cause chain of %s", thrown).isTrue();
            assertThat(sql.getSQLState()).isEqualTo(CHECK_VIOLATION);
            assertThat(sql.getMessage()).contains("is confirmed");
        });
    }
}
