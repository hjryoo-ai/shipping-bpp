package com.example.bpp.planning.internal.domain;

import com.example.bpp.masterdata.AccountView;
import com.example.bpp.masterdata.TradeView;
import com.example.bpp.planning.PlanLineInput;
import com.example.bpp.shared.LineValue;
import com.example.bpp.shared.Money;
import com.example.bpp.shared.Period;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Currency;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

/**
 * Turns a bulk line update into checked {@link LineChange}s, or fails with every problem of every line
 * (INV-P2 to INV-P5, unknown trade or account, a key named twice, column limits). Pure: the trades
 * and accounts are read once by the caller and passed in as maps.
 */
final class PlanLineChecks {

    private static final Pattern CURRENCY = Pattern.compile("^[A-Z]{3}$");

    /** {@code plan_line.value numeric(19,4)}. */
    private static final int VALUE_PRECISION = 19;
    private static final int VALUE_SCALE = 4;

    private PlanLineChecks() {}

    /**
     * @param tradesByCode every trade by code
     * @param accountsByCode every account by code
     * @throws com.example.bpp.shared.ValidationFailedException with every violation, pointers from the
     *     request body root ({@code lines[2].value})
     */
    static List<LineChange> check(List<PlanLineInput> lines, int fiscalYear, int maxLines,
            Map<String, TradeView> tradesByCode, Map<String, AccountView> accountsByCode) {
        Checks checks = new Checks();
        if (lines == null || lines.isEmpty()) {
            checks.add("lines", "must contain at least one line");
            checks.throwIfAny();
        }
        if (lines.size() > maxLines) {
            checks.add("lines", "must contain at most " + maxLines + " lines");
            checks.throwIfAny();
        }
        List<LineChange> changes = new ArrayList<>(lines.size());
        Map<String, Integer> firstIndexOfKey = new HashMap<>();
        for (int i = 0; i < lines.size(); i++) {
            String at = "lines[" + i + "]";
            PlanLineInput line = lines.get(i);
            if (line == null) {
                checks.add(at, "must not be null");
                continue;
            }
            Period period = line.period();
            if (period == null) {
                checks.add(at + ".period", "is required");
            } else if (period.year() != fiscalYear) {
                checks.add(at + ".period", "must be in fiscal year " + fiscalYear);
            }
            TradeView trade = null;
            if (line.tradeCode() == null || line.tradeCode().isBlank()) {
                checks.add(at + ".tradeCode", "is required");
            } else {
                trade = tradesByCode.get(line.tradeCode());
                checks.require(trade != null, at + ".tradeCode", "Unknown trade code " + line.tradeCode());
            }
            AccountView account = null;
            if (line.accountCode() == null || line.accountCode().isBlank()) {
                checks.add(at + ".accountCode", "is required");
            } else {
                account = accountsByCode.get(line.accountCode());
                checks.require(account != null, at + ".accountCode", "Unknown account code " + line.accountCode());
            }
            LineValue value = line.value() == null ? null : value(line, account, at, checks);
            if (period == null || trade == null || account == null) {
                continue;
            }
            String key = period + "/" + trade.code() + "/" + account.code();
            Integer first = firstIndexOfKey.putIfAbsent(key, i);
            if (first != null) {
                checks.add(at, "duplicates lines[" + first + "] (" + key + ")");
                continue;
            }
            if (line.value() == null) {
                changes.add(new LineChange.Remove(period, trade.id(), account.id()));
            } else if (value != null) {
                changes.add(new LineChange.Put(period, trade.id(), account.id(), value));
            }
        }
        checks.throwIfAny();
        return List.copyOf(changes);
    }

    /** The value of a line to keep, or {@code null} after recording why it cannot be kept. */
    private static LineValue value(PlanLineInput line, AccountView account, String at, Checks checks) {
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
        // Money rounds the amount to the currency's decimals (HALF_UP), docs/02-domain-model.md section 1.
        Money money = new Money(number, iso);
        if (!Checks.fits(money.amount(), VALUE_PRECISION, VALUE_SCALE)) {
            checks.add(at + ".value", "must have at most 15 integer digits");
            return null;
        }
        return new LineValue.Amount(money);
    }

    /** The currency, or {@code null} when {@code code} is not an ISO 4217 code usable as {@link Money}. */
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
