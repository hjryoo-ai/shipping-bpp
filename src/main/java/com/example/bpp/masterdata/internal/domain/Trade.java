package com.example.bpp.masterdata.internal.domain;

import com.example.bpp.masterdata.TradeView;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.Version;
import java.time.Instant;
import java.util.Objects;

/** Table {@code trade}. */
@Entity
@Table(name = "trade")
public class Trade {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "code", nullable = false, length = 20)
    private String code;

    @Column(name = "name", nullable = false, length = 100)
    private String name;

    @Column(name = "origin_region", nullable = false, length = 40)
    private String originRegion;

    @Column(name = "destination_region", nullable = false, length = 40)
    private String destinationRegion;

    @Column(name = "round_voyage_days")
    private Integer roundVoyageDays;

    @Column(name = "active", nullable = false)
    private boolean active;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    @Version
    @Column(name = "row_version", nullable = false)
    private long rowVersion;

    protected Trade() {}

    Trade(String code, String name, String originRegion, String destinationRegion, Integer roundVoyageDays, Instant now) {
        this.code = Objects.requireNonNull(code, "code");
        this.name = Objects.requireNonNull(name, "name");
        this.originRegion = Objects.requireNonNull(originRegion, "originRegion");
        this.destinationRegion = Objects.requireNonNull(destinationRegion, "destinationRegion");
        this.roundVoyageDays = roundVoyageDays;
        this.active = true;
        this.createdAt = Objects.requireNonNull(now, "now");
        this.updatedAt = now;
    }

    public Long getId() {
        return id;
    }

    /** Sets {@code active}; returns whether it changed. {@code updatedAt} moves only on a change. */
    boolean changeActive(boolean active, Instant now) {
        if (this.active == active) {
            return false;
        }
        this.active = active;
        this.updatedAt = Objects.requireNonNull(now, "now");
        return true;
    }

    TradeView toView() {
        return new TradeView(id, code, name, originRegion, destinationRegion, roundVoyageDays, active);
    }

    @Override
    public boolean equals(Object other) {
        return this == other || (other instanceof Trade trade && id != null && id.equals(trade.id));
    }

    @Override
    public int hashCode() {
        return Trade.class.hashCode();
    }
}
