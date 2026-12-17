package com.example.bpp.planning.internal.domain;

import com.example.bpp.planning.PlanVersionStatus;
import com.example.bpp.planning.PlanVersionType;
import com.example.bpp.planning.PlanVersionView;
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

/**
 * Table {@code plan_version}. The FX rate set and the base version are kept as identifiers only.
 * The only state change is {@link #confirm}; the trigger {@code trg_plan_version_guard} refuses any
 * change to a confirmed row (INV-P1).
 */
@Entity
@Table(name = "plan_version")
public class PlanVersion {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "code", nullable = false, length = 40)
    private String code;

    @Enumerated(EnumType.STRING)
    @Column(name = "type", nullable = false, length = 10)
    private PlanVersionType type;

    @Column(name = "fiscal_year", nullable = false)
    private int fiscalYear;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false, length = 10)
    private PlanVersionStatus status;

    @Column(name = "base_version_id")
    private Long baseVersionId;

    @Column(name = "fx_rate_set_id", nullable = false)
    private long fxRateSetId;

    @Column(name = "description", length = 200)
    private String description;

    @Column(name = "created_by", nullable = false, length = 100)
    private String createdBy;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    @Column(name = "confirmed_by", length = 100)
    private String confirmedBy;

    @Column(name = "confirmed_at")
    private Instant confirmedAt;

    @Version
    @Column(name = "row_version", nullable = false)
    private long rowVersion;

    protected PlanVersion() {}

    PlanVersion(String code, PlanVersionType type, int fiscalYear, Long baseVersionId, long fxRateSetId,
            String description, String createdBy, Instant now) {
        this.code = Objects.requireNonNull(code, "code");
        this.type = Objects.requireNonNull(type, "type");
        this.fiscalYear = fiscalYear;
        this.status = PlanVersionStatus.DRAFT;
        this.baseVersionId = baseVersionId;
        this.fxRateSetId = fxRateSetId;
        this.description = description;
        this.createdBy = Objects.requireNonNull(createdBy, "createdBy");
        this.createdAt = Objects.requireNonNull(now, "now");
    }

    public Long getId() {
        return id;
    }

    String code() {
        return code;
    }

    int fiscalYear() {
        return fiscalYear;
    }

    long fxRateSetId() {
        return fxRateSetId;
    }

    boolean isDraft() {
        return status == PlanVersionStatus.DRAFT;
    }

    /** DRAFT to CONFIRMED. Callers check the conditions (INV-P6) and lock the FX rate set (INV-P7) first. */
    void confirm(String actor, Instant now) {
        if (!isDraft()) {
            throw new IllegalStateException("Plan version " + code + " is already confirmed");
        }
        status = PlanVersionStatus.CONFIRMED;
        confirmedBy = Objects.requireNonNull(actor, "actor");
        confirmedAt = Objects.requireNonNull(now, "now");
    }

    PlanVersionView toView() {
        return new PlanVersionView(id, code, type, fiscalYear, status, baseVersionId, fxRateSetId, description,
                createdBy, createdAt, confirmedBy, confirmedAt);
    }

    @Override
    public boolean equals(Object other) {
        return this == other || (other instanceof PlanVersion version && id != null && id.equals(version.id));
    }

    @Override
    public int hashCode() {
        return PlanVersion.class.hashCode();
    }
}
