package com.example.bpp.planning.internal.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.example.bpp.masterdata.AccountType;
import com.example.bpp.masterdata.AccountUnit;
import com.example.bpp.masterdata.AccountView;
import com.example.bpp.masterdata.CostClass;
import com.example.bpp.masterdata.TradeView;
import com.example.bpp.planning.PlanLineInput;
import com.example.bpp.shared.LineValue;
import com.example.bpp.shared.Money;
import com.example.bpp.shared.Period;
import com.example.bpp.shared.ValidationFailedException;
import java.math.BigDecimal;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** {@link PlanLineChecks} without Spring or a database. */
class PlanLineChecksTests {

    private static final Map<String, TradeView> TRADES = Map.of(
            "KR-EU", new TradeView(1, "KR-EU", "Korea to Europe", "KOREA", "EUROPE", 60, true));

    private static final Map<String, AccountView> ACCOUNTS = Map.of(
            "VOL_CEU", new AccountView(11, "VOL_CEU", "Lifted volume", AccountType.VOLUME, AccountUnit.CEU, null, 10),
            "COST_CARGO", new AccountView(19, "COST_CARGO", "Cargo handling cost", AccountType.COST, AccountUnit.MONEY,
                    CostClass.VOYAGE, 90));

    private static final Period JAN = Period.of(2027, 1);

    @Test
    void turnsValidLinesIntoPutsAndRemoves() {
        List<LineChange> changes = check(5,
                new PlanLineInput(JAN, "KR-EU", "VOL_CEU", new BigDecimal("12000.1234"), null),
                new PlanLineInput(JAN, "KR-EU", "COST_CARGO", null, "KRW"));

        assertThat(changes).containsExactly(
                new LineChange.Put(JAN, 1, 11, new LineValue.Quantity(new BigDecimal("12000.1234"))),
                new LineChange.Remove(JAN, 1, 19));
    }

    @Test
    void roundsAnAmountToTheDecimalsOfItsCurrency() {
        List<LineChange> changes = check(5, new PlanLineInput(JAN, "KR-EU", "COST_CARGO", new BigDecimal("1000000.5"), "KRW"));

        assertThat(changes).containsExactly(
                new LineChange.Put(JAN, 1, 19, new LineValue.Amount(Money.of("1000001", "KRW"))));
    }

    @Test
    void rejectsAQuantityWithMoreThanFourDecimalsWithoutRounding() {
        assertThatThrownBy(() -> check(5, new PlanLineInput(JAN, "KR-EU", "VOL_CEU", new BigDecimal("1.00001"), null)))
                .isInstanceOfSatisfying(ValidationFailedException.class, e -> assertThat(e.errors())
                        .extracting(v -> v.pointer() + ": " + v.message())
                        .containsExactly("lines[0].value: must have at most 15 integer digits and 4 decimals"));
    }

    @Test
    void acceptsTrailingZerosBeyondFourDecimals() {
        List<LineChange> changes = check(5, new PlanLineInput(JAN, "KR-EU", "VOL_CEU", new BigDecimal("1.000000"), null));

        assertThat(changes).hasSize(1);
    }

    @Test
    void rejectsMoreLinesThanTheLimitBeforeLookingAtThem() {
        assertThatThrownBy(() -> check(1,
                        new PlanLineInput(null, null, null, null, null),
                        new PlanLineInput(null, null, null, null, null)))
                .isInstanceOfSatisfying(ValidationFailedException.class, e -> assertThat(e.errors())
                        .extracting(v -> v.pointer() + ": " + v.message())
                        .containsExactly("lines: must contain at most 1 lines"));
    }

    @Test
    void rejectsAnEmptyList() {
        assertThatThrownBy(() -> check(5))
                .isInstanceOfSatisfying(ValidationFailedException.class, e -> assertThat(e.errors())
                        .extracting(v -> v.pointer()).containsExactly("lines"));
    }

    @Test
    void reportsMissingFieldsOfEveryLine() {
        assertThatThrownBy(() -> check(5, new PlanLineInput(null, " ", null, BigDecimal.ONE, null), null))
                .isInstanceOfSatisfying(ValidationFailedException.class, e -> assertThat(e.errors())
                        .extracting(v -> v.pointer() + ": " + v.message())
                        .containsExactly(
                                "lines[0].period: is required",
                                "lines[0].tradeCode: is required",
                                "lines[0].accountCode: is required",
                                "lines[1]: must not be null"));
    }

    @Test
    @DisplayName("INV-P3 삭제 줄과 입력 줄이 같은 키를 가리키면 중복이다")
    void treatsADeletionOfTheSameKeyAsADuplicate() {
        assertThatThrownBy(() -> check(5,
                        new PlanLineInput(JAN, "KR-EU", "VOL_CEU", null, null),
                        new PlanLineInput(JAN, "KR-EU", "VOL_CEU", BigDecimal.ONE, null)))
                .isInstanceOfSatisfying(ValidationFailedException.class, e -> assertThat(e.errors())
                        .extracting(v -> v.pointer() + ": " + v.message())
                        .containsExactly("lines[1]: duplicates lines[0] (2027-01/KR-EU/VOL_CEU)"));
    }

    @Test
    @DisplayName("INV-P4 통화 코드는 ISO 4217이어야 한다")
    void rejectsACurrencyThatIsNotIso4217() {
        assertThatThrownBy(() -> check(5,
                        new PlanLineInput(JAN, "KR-EU", "COST_CARGO", BigDecimal.ONE, "ABC"),
                        new PlanLineInput(JAN.next(), "KR-EU", "COST_CARGO", BigDecimal.ONE, "XXX")))
                .isInstanceOfSatisfying(ValidationFailedException.class, e -> assertThat(e.errors())
                        .extracting(v -> v.pointer())
                        .containsExactly("lines[0].currency", "lines[1].currency"));
    }

    private static List<LineChange> check(int maxLines, PlanLineInput... lines) {
        return PlanLineChecks.check(Arrays.asList(lines), 2027, maxLines, TRADES, ACCOUNTS);
    }
}
