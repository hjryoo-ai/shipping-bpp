package com.example.bpp.masterdata.internal.domain;

import com.example.bpp.masterdata.AccountType;
import com.example.bpp.masterdata.AccountUnit;
import com.example.bpp.masterdata.AccountView;
import com.example.bpp.masterdata.CostClass;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import org.hibernate.annotations.Immutable;

/** Table {@code account}: ten fixed rows seeded by the baseline migration. Never written. */
@Entity
@Immutable
@Table(name = "account")
public class Account {

    @Id
    private Long id;

    @Column(name = "code", nullable = false, length = 30)
    private String code;

    @Column(name = "name", nullable = false, length = 100)
    private String name;

    @Enumerated(EnumType.STRING)
    @Column(name = "type", nullable = false, length = 10)
    private AccountType type;

    @Enumerated(EnumType.STRING)
    @Column(name = "unit", nullable = false, length = 10)
    private AccountUnit unit;

    @Enumerated(EnumType.STRING)
    @Column(name = "cost_class", length = 10)
    private CostClass costClass;

    @Column(name = "sort_order", nullable = false)
    private int sortOrder;

    protected Account() {}

    AccountView toView() {
        return new AccountView(id, code, name, type, unit, costClass, sortOrder);
    }

    @Override
    public boolean equals(Object other) {
        return this == other || (other instanceof Account account && id != null && id.equals(account.id));
    }

    @Override
    public int hashCode() {
        return Account.class.hashCode();
    }
}
