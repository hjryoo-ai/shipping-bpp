package com.example.bpp.planning.internal.domain;

import com.example.bpp.shared.Period;
import jakarta.persistence.Column;
import jakarta.persistence.Convert;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.math.BigDecimal;
import java.time.Instant;
import org.hibernate.annotations.Immutable;

/**
 * Table {@code plan_line}, read only. Lines are written in batches with SQL by {@link PlanLineWriter},
 * the one place that writes them. Trade and account are identifiers of masterdata rows.
 */
@Entity
@Immutable
@Table(name = "plan_line")
public class PlanLine {

    @Id
    private Long id;

    @Column(name = "plan_version_id", nullable = false)
    private long planVersionId;

    @Convert(converter = PeriodConverter.class)
    @Column(name = "period", nullable = false)
    private Period period;

    @Column(name = "trade_id", nullable = false)
    private long tradeId;

    @Column(name = "account_id", nullable = false)
    private long accountId;

    @Column(name = "value", nullable = false, precision = 19, scale = 4)
    private BigDecimal value;

    @Column(name = "currency", length = 3)
    private String currency;

    @Column(name = "updated_by", nullable = false, length = 100)
    private String updatedBy;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    protected PlanLine() {}

    public Long getId() {
        return id;
    }

    Period period() {
        return period;
    }

    long tradeId() {
        return tradeId;
    }

    long accountId() {
        return accountId;
    }

    BigDecimal value() {
        return value;
    }

    /** {@code null} for a quantity. */
    String currency() {
        return currency;
    }

    @Override
    public boolean equals(Object other) {
        return this == other || (other instanceof PlanLine line && id != null && id.equals(line.id));
    }

    @Override
    public int hashCode() {
        return PlanLine.class.hashCode();
    }
}
