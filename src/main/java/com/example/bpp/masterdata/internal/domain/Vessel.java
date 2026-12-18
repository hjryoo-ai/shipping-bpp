package com.example.bpp.masterdata.internal.domain;

import com.example.bpp.masterdata.Ownership;
import com.example.bpp.masterdata.VesselView;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.Version;
import java.time.Instant;
import java.util.Objects;

/** Table {@code vessel}. */
@Entity
@Table(name = "vessel")
public class Vessel {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "imo_number", nullable = false, length = 7)
    private String imoNumber;

    @Column(name = "name", nullable = false, length = 100)
    private String name;

    @Column(name = "capacity_ceu", nullable = false)
    private int capacityCeu;

    @Enumerated(EnumType.STRING)
    @Column(name = "ownership", nullable = false, length = 10)
    private Ownership ownership;

    @Column(name = "active", nullable = false)
    private boolean active;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    @Version
    @Column(name = "row_version", nullable = false)
    private long rowVersion;

    protected Vessel() {}

    Vessel(String imoNumber, String name, int capacityCeu, Ownership ownership, Instant now) {
        this.imoNumber = Objects.requireNonNull(imoNumber, "imoNumber");
        this.name = Objects.requireNonNull(name, "name");
        this.capacityCeu = capacityCeu;
        this.ownership = Objects.requireNonNull(ownership, "ownership");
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

    VesselView toView() {
        return new VesselView(id, imoNumber, name, capacityCeu, ownership, active);
    }

    @Override
    public boolean equals(Object other) {
        return this == other || (other instanceof Vessel vessel && id != null && id.equals(vessel.id));
    }

    @Override
    public int hashCode() {
        return Vessel.class.hashCode();
    }
}
