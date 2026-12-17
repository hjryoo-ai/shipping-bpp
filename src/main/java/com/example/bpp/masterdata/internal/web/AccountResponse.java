package com.example.bpp.masterdata.internal.web;

import com.example.bpp.masterdata.AccountType;
import com.example.bpp.masterdata.AccountUnit;
import com.example.bpp.masterdata.AccountView;
import com.example.bpp.masterdata.CostClass;

/** Contract schema {@code Account}. {@code costClass} is {@code null} except for {@code COST} accounts. */
record AccountResponse(String code, String name, AccountType type, AccountUnit unit, CostClass costClass, int sortOrder) {

    static AccountResponse of(AccountView account) {
        return new AccountResponse(account.code(), account.name(), account.type(), account.unit(),
                account.costClass(), account.sortOrder());
    }
}
