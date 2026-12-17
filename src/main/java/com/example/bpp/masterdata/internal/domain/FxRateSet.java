package com.example.bpp.masterdata.internal.domain;

import com.example.bpp.masterdata.FxRateSetView;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.Objects;

/** Table {@code fx_rate_set}. The rates live in {@code fx_rate} and are written with SQL. */
@Entity
@Table(name = "fx_rate_set")
public class FxRateSet {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "code", nullable = false, length = 40)
    private String code;

    @Column(name = "description", length = 200)
    private String description;

    @Column(name = "locked", nullable = false)
    private boolean locked;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    protected FxRateSet() {}

    FxRateSet(String code, String description, Instant now) {
        this.code = Objects.requireNonNull(code, "code");
        this.description = description;
        this.locked = false;
        this.createdAt = Objects.requireNonNull(now, "now");
    }

    public Long getId() {
        return id;
    }

    String code() {
        return code;
    }

    boolean isLocked() {
        return locked;
    }

    /** INV-M1: once locked, never unlocked. */
    void lock() {
        locked = true;
    }

    FxRateSetView toView() {
        return new FxRateSetView(id, code, description, locked);
    }

    @Override
    public boolean equals(Object other) {
        return this == other || (other instanceof FxRateSet set && id != null && id.equals(set.id));
    }

    @Override
    public int hashCode() {
        return FxRateSet.class.hashCode();
    }
}
