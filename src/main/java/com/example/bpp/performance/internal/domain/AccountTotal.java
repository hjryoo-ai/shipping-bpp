package com.example.bpp.performance.internal.domain;

import com.example.bpp.masterdata.AccountView;
import com.example.bpp.shared.LineValue;
import com.example.bpp.shared.Money;
import java.util.Objects;

/**
 * The value of one account in one scope, an input of {@link KpiCalculator}. A {@code MONEY} account
 * has a USD amount, any other account a quantity.
 */
record AccountTotal(AccountView account, LineValue value) {

    AccountTotal {
        Objects.requireNonNull(account, "account");
        Objects.requireNonNull(value, "value");
        boolean usd = switch (value) {
            case LineValue.Quantity _ -> false;
            case LineValue.Amount(Money money) -> {
                if (!money.isUsd()) {
                    throw new IllegalArgumentException("KPIs are computed from USD amounts: " + money);
                }
                yield true;
            }
        };
        if (usd != account.isMoney()) {
            throw new IllegalArgumentException("Value " + value + " does not fit account " + account.code());
        }
    }
}
