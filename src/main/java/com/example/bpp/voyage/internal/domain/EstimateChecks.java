package com.example.bpp.voyage.internal.domain;

import com.example.bpp.masterdata.AccountView;
import com.example.bpp.masterdata.FuelGrade;
import com.example.bpp.shared.LineValue;
import com.example.bpp.shared.Money;
import com.example.bpp.shared.Period;
import com.example.bpp.voyage.BunkerAmount;
import com.example.bpp.voyage.BunkerConsumption;
import com.example.bpp.voyage.BunkerInput;
import com.example.bpp.voyage.EstimateLineInput;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Currency;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.BiFunction;
import java.util.regex.Pattern;

/**
 * Turns an estimate request into checked lines, or fails with every problem of every line and of the
 * bunker consumption. Pure: accounts and fuel prices are passed in.
 */
final class EstimateChecks {

    static final String BUNKER_ACCOUNT = "COST_BUNKER";

    private static final Pattern CURRENCY = Pattern.compile("^[A-Z]{3}$");

    /** {@code voyage_estimate_line.value numeric(19,4)}. */
    private static final int VALUE_PRECISION = 19;
    private static final int VALUE_SCALE = 4;

    private EstimateChecks() {}

    /** A checked estimate line. */
    record CheckedLine(AccountView account, LineValue value) {}

    /**
     * @param accountsByCode every account by code
     * @param departure the departure month, whose fuel price converts the bunker consumption (INV-V1)
     * @param fuelPrice the USD price per ton of a grade in a month, if there is one
     * @return the lines to store, at most one per account
     * @throws com.example.bpp.shared.ValidationFailedException with every violation
     */
    static List<CheckedLine> check(List<EstimateLineInput> lines, BunkerConsumption bunker,
            Map<String, AccountView> accountsByCode, Period departure,
            BiFunction<Period, FuelGrade, Optional<Money>> fuelPrice) {
        Checks checks = new Checks();
        if (lines == null) {
            checks.add("lines", "is required");
            checks.throwIfAny();
        }
        List<CheckedLine> checked = new ArrayList<>(lines.size() + 1);
        Map<String, Integer> firstIndexOfAccount = new HashMap<>();
        BunkerInput bunkerInput = null;
        Integer bunkerLine = null;
        for (int i = 0; i < lines.size(); i++) {
            String at = "lines[" + i + "]";
            EstimateLineInput line = lines.get(i);
            if (line == null) {
                checks.add(at, "must not be null");
                continue;
            }
            AccountView account = null;
            if (line.accountCode() == null || line.accountCode().isBlank()) {
                checks.add(at + ".accountCode", "is required");
            } else {
                account = accountsByCode.get(line.accountCode());
                if (account == null) {
                    checks.add(at + ".accountCode", "Unknown account code " + line.accountCode());
                }
            }
            LineValue value = null;
            if (line.value() == null) {
                checks.add(at + ".value", "is required");
            } else {
                value = value(line, account, at, checks);
            }
            if (account == null) {
                continue;
            }
            Integer first = firstIndexOfAccount.putIfAbsent(account.code(), i);
            if (first != null) {
                checks.add(at, "duplicates lines[" + first + "] (" + account.code() + ")");
                continue;
            }
            if (account.code().equals(BUNKER_ACCOUNT)) {
                bunkerLine = i;
                if (value instanceof LineValue.Amount(Money money)) {
                    bunkerInput = new BunkerAmount(money);
                }
            } else if (value != null) {
                checked.add(new CheckedLine(account, value));
            }
        }
        if (bunker != null) {
            if (bunkerLine != null) {
                checks.add("bunker", "must be left out when lines[" + bunkerLine + "] gives " + BUNKER_ACCOUNT);
            } else {
                bunkerInput = consumption(bunker, departure, fuelPrice, checks);
            }
        }
        checks.throwIfAny();
        if (bunkerInput != null) {
            AccountView bunkerAccount = accountsByCode.get(BUNKER_ACCOUNT);
            checked.add(new CheckedLine(bunkerAccount, new LineValue.Amount(bunkerCost(bunkerInput, departure, fuelPrice))));
        }
        return List.copyOf(checked);
    }

    /** The {@code COST_BUNKER} amount to store (INV-V1). Called only after the inputs were checked. */
    static Money bunkerCost(BunkerInput bunker, Period departure, BiFunction<Period, FuelGrade, Optional<Money>> fuelPrice) {
        return switch (bunker) {
            case BunkerAmount(Money amount) -> amount;
            case BunkerConsumption(BigDecimal tons, FuelGrade grade) ->
                    Money.usd(tons.multiply(fuelPrice.apply(departure, grade).orElseThrow().amount()));
        };
    }

    /** The consumption when it can be priced, or {@code null} after recording why not. */
    private static BunkerInput consumption(BunkerConsumption bunker, Period departure,
            BiFunction<Period, FuelGrade, Optional<Money>> fuelPrice, Checks checks) {
        boolean valid = true;
        if (bunker.tons().signum() < 0) {
            checks.add("bunker.tons", "must be zero or greater");
            valid = false;
        }
        if (!Checks.fits(bunker.tons(), VALUE_PRECISION, VALUE_SCALE)) {
            checks.add("bunker.tons", "must have at most 15 integer digits and 4 decimals");
            valid = false;
        }
        Optional<Money> price = fuelPrice.apply(departure, bunker.grade());
        if (price.isEmpty()) {
            checks.add("bunker.fuelGrade", "No " + bunker.grade() + " fuel price for " + departure
                    + ", the departure month");
            return null;
        }
        if (!valid) {
            return null;
        }
        Money cost = Money.usd(bunker.tons().multiply(price.get().amount()));
        if (!Checks.fits(cost.amount(), VALUE_PRECISION, VALUE_SCALE)) {
            checks.add("bunker.tons", "gives a bunker cost too large to store");
            return null;
        }
        return bunker;
    }

    /** The value of a line to keep, or {@code null} after recording why it cannot be kept. */
    private static LineValue value(EstimateLineInput line, AccountView account, String at, Checks checks) {
        BigDecimal number = line.value();
        boolean valid = true;
        if (number.signum() < 0) {
            checks.add(at + ".value", "must be zero or greater");
            valid = false;
        }
        if (account == null) {
            return null;
        }
        String currency = line.currency();
        if (!account.isMoney()) {
            if (currency != null) {
                checks.add(at + ".currency", "must be empty for " + account.unit() + " account " + account.code());
                valid = false;
            }
            if (!Checks.fits(number, VALUE_PRECISION, VALUE_SCALE)) {
                checks.add(at + ".value", "must have at most 15 integer digits and 4 decimals");
                valid = false;
            }
            return valid ? new LineValue.Quantity(number) : null;
        }
        if (currency == null) {
            checks.add(at + ".currency", "is required for MONEY account " + account.code());
            return null;
        }
        Currency iso = isoCurrency(currency);
        if (iso == null) {
            checks.add(at + ".currency", "must be an ISO 4217 currency code");
            return null;
        }
        if (!valid) {
            return null;
        }
        // Money rounds the amount to the currency's decimals (HALF_UP), as for plan lines.
        Money money = new Money(number, iso);
        if (!Checks.fits(money.amount(), VALUE_PRECISION, VALUE_SCALE)) {
            checks.add(at + ".value", "must have at most 15 integer digits");
            return null;
        }
        return new LineValue.Amount(money);
    }

    private static Currency isoCurrency(String code) {
        if (!CURRENCY.matcher(code).matches()) {
            return null;
        }
        try {
            Currency currency = Currency.getInstance(code);
            return currency.getDefaultFractionDigits() < 0 ? null : currency;
        } catch (IllegalArgumentException e) {
            return null;
        }
    }
}
