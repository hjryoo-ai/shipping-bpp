package com.example.bpp.masterdata;

import java.util.Objects;

/**
 * One of the ten fixed accounts ({@code docs/02-domain-model.md} section 2).
 *
 * @param costClass set only for {@code COST} accounts, otherwise {@code null}
 * @param sortOrder the display order; {@link Accounts#list()} is sorted by it
 */
public record AccountView(
        long id, String code, String name, AccountType type, AccountUnit unit, CostClass costClass, int sortOrder) {

    public AccountView {
        Objects.requireNonNull(code, "code");
        Objects.requireNonNull(name, "name");
        Objects.requireNonNull(type, "type");
        Objects.requireNonNull(unit, "unit");
    }

    /** True when values of this account are amounts with a currency (INV-P4, INV-A4). */
    public boolean isMoney() {
        return unit == AccountUnit.MONEY;
    }

    public boolean isRevenue() {
        return type == AccountType.REVENUE;
    }

    public boolean isCost() {
        return type == AccountType.COST;
    }
}
