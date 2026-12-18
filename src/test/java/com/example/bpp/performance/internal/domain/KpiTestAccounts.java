package com.example.bpp.performance.internal.domain;

import com.example.bpp.masterdata.AccountType;
import com.example.bpp.masterdata.AccountUnit;
import com.example.bpp.masterdata.AccountView;
import com.example.bpp.masterdata.CostClass;
import com.example.bpp.shared.LineValue;
import com.example.bpp.shared.Money;
import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;

/** The ten fixed accounts of {@code V1__baseline.sql} as views, and account totals built from them, without Spring. */
final class KpiTestAccounts {

    static final List<AccountView> ALL = List.of(
            new AccountView(1, "VOL_CEU", "Lifted volume", AccountType.VOLUME, AccountUnit.CEU, null, 10),
            new AccountView(2, "CAP_CEU", "Deployed capacity", AccountType.CAPACITY, AccountUnit.CEU, null, 20),
            new AccountView(3, "DAYS_VOYAGE", "Voyage days", AccountType.DAYS, AccountUnit.DAY, null, 30),
            new AccountView(4, "REV_FREIGHT", "Freight revenue", AccountType.REVENUE, AccountUnit.MONEY, null, 40),
            new AccountView(5, "REV_OTHER", "Other revenue", AccountType.REVENUE, AccountUnit.MONEY, null, 50),
            new AccountView(6, "COST_BUNKER", "Bunker cost", AccountType.COST, AccountUnit.MONEY, CostClass.VOYAGE, 60),
            new AccountView(7, "COST_PORT", "Port cost", AccountType.COST, AccountUnit.MONEY, CostClass.VOYAGE, 70),
            new AccountView(8, "COST_CANAL", "Canal dues", AccountType.COST, AccountUnit.MONEY, CostClass.VOYAGE, 80),
            new AccountView(9, "COST_CARGO", "Cargo handling cost", AccountType.COST, AccountUnit.MONEY, CostClass.VOYAGE, 90),
            new AccountView(10, "COST_CHARTER", "Charter hire", AccountType.COST, AccountUnit.MONEY, CostClass.VESSEL, 100));

    static final Map<String, AccountView> BY_CODE = ALL.stream()
            .collect(Collectors.toMap(AccountView::code, Function.identity()));

    private KpiTestAccounts() {}

    static AccountView account(String code) {
        return BY_CODE.get(code);
    }

    /** A USD amount for a MONEY account, a quantity otherwise. */
    static LineValue value(String accountCode, String number) {
        return account(accountCode).isMoney()
                ? new LineValue.Amount(Money.usd(number))
                : new LineValue.Quantity(new BigDecimal(number));
    }

    static AccountTotal total(String accountCode, String number) {
        return new AccountTotal(account(accountCode), value(accountCode, number));
    }
}
