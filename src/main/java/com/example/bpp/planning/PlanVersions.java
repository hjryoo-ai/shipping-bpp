package com.example.bpp.planning;

import com.example.bpp.shared.Period;
import java.util.List;
import java.util.Optional;

/**
 * Plan versions and their lines.
 *
 * <p>Every method joins the caller's transaction when there is one, so a module that writes its own
 * tables and calls this API commits or rolls back with it. Writing methods need a read-write
 * transaction. {@code actor} is the JWT {@code sub} of the user.
 *
 * <p>A {@code CONFIRMED} version and its lines never change (INV-P1): every writing method answers
 * {@link com.example.bpp.shared.PlanVersionNotDraftException} first, and database triggers stop any
 * other path.
 */
public interface PlanVersions {

    /**
     * Versions newest first (creation time, then id, descending).
     *
     * @param fiscalYear only this fiscal year; {@code null} for all
     * @param status only this status; {@code null} for all
     */
    List<PlanVersionView> list(Integer fiscalYear, PlanVersionStatus status);

    /** The version; empty when it does not exist. Gives the status, fiscal year and pinned FX rate set (INV-C2). */
    Optional<PlanVersionView> findById(long planVersionId);

    /**
     * Creates a {@code DRAFT} version. With {@code baseVersionId}, copies every line of the base version,
     * whatever its status, then lets every {@link PlanVersionCopyParticipant} copy its data (the deployment
     * plan) in the same transaction, and pins the base version's FX rate set unless another is given (INV-P8).
     *
     * @throws com.example.bpp.shared.ValidationFailedException with every violation: {@code code} (format,
     *     or a version with that code exists), {@code type}, {@code fiscalYear} (range, or not the base
     *     version's fiscal year), {@code description}, {@code baseVersionId} (no such version),
     *     {@code fxRateSetId} (no such set, or missing without a base version)
     */
    PlanVersionView create(NewPlanVersion version, String actor);

    /**
     * Deletes a {@code DRAFT} version with its lines. Audited as {@code PLAN_VERSION_DELETED}.
     *
     * @throws com.example.bpp.shared.NotFoundException when the version does not exist
     * @throws com.example.bpp.shared.PlanVersionNotDraftException when it is {@code CONFIRMED} (INV-P1)
     * @throws com.example.bpp.shared.ValidationFailedException when another version was copied from it
     */
    void delete(long planVersionId, String actor);

    /**
     * Lines ordered by period, trade code and account sort order.
     *
     * @param period only this month; {@code null} for all
     * @param tradeCode only this trade; {@code null} for all. An unknown code gives no lines
     * @throws com.example.bpp.shared.NotFoundException when the version does not exist
     */
    List<PlanLineView> listLines(long planVersionId, Period period, String tradeCode);

    /**
     * Inserts or overwrites the given lines; a line with a {@code null} value is deleted; lines not
     * named are kept. All or nothing: when any line breaks a rule nothing is written.
     *
     * @throws com.example.bpp.shared.NotFoundException when the version does not exist
     * @throws com.example.bpp.shared.PlanVersionNotDraftException when it is {@code CONFIRMED} (INV-P1)
     * @throws com.example.bpp.shared.ValidationFailedException with one error per problem, pointer
     *     {@code lines} (empty, or more than {@code bpp.plan.max-lines-per-request} lines) or
     *     {@code lines[i]} / {@code lines[i].<field>}: a missing field, an unknown trade or account, a
     *     month outside the fiscal year (INV-P2), the same (month, trade, account) twice (INV-P3), a
     *     currency against the account unit or not ISO 4217 (INV-P4), a negative value (INV-P5), a
     *     quantity with more than 4 decimals or a value too large for {@code numeric(19,4)}
     */
    void putLines(long planVersionId, List<PlanLineInput> lines, String actor);

    /**
     * Locks a {@code DRAFT} version for the rest of the caller's read-write transaction
     * ({@code select ... for update}, the same row lock that line changes, confirmation and deletion take).
     * A module that keeps its own data per version calls this first, so that the version cannot be
     * confirmed while that data changes (INV-D2).
     *
     * @return the version as locked
     * @throws com.example.bpp.shared.NotFoundException when the version does not exist
     * @throws com.example.bpp.shared.PlanVersionNotDraftException when it is {@code CONFIRMED} (INV-P1, INV-D2)
     */
    PlanVersionView lockDraft(long planVersionId);

    /**
     * Writes the {@code CAP_CEU} line of each given (month, trade), inserting or overwriting it; other lines
     * are kept (INV-D3). Takes the version's row lock like {@link #lockDraft(long)}. The caller has checked
     * the values: a month outside the fiscal year (INV-P2), an unknown trade, a negative value, a value that
     * does not fit {@code numeric(19,4)} or a (month, trade) named twice is a programming error.
     *
     * @throws com.example.bpp.shared.NotFoundException when the version does not exist
     * @throws com.example.bpp.shared.PlanVersionNotDraftException when it is {@code CONFIRMED}
     * @throws IllegalArgumentException when a value breaks one of the rules above; nothing is written
     */
    void rewriteCapacity(long planVersionId, List<PlanCapacity> capacities, String actor);

    /**
     * Confirms a {@code DRAFT} version. In one transaction: locks its FX rate set (INV-P7), checks the
     * confirmation conditions (INV-P6), sets {@code CONFIRMED} and writes the audit entry
     * {@code PLAN_VERSION_CONFIRMED}. When a condition fails, nothing changes and the set stays unlocked.
     *
     * @throws com.example.bpp.shared.NotFoundException when the version does not exist
     * @throws com.example.bpp.shared.PlanVersionNotDraftException when it is already {@code CONFIRMED}
     * @throws com.example.bpp.shared.PlanVersionNotConfirmableException with every violated condition:
     *     pointer {@code lines} when there are no lines, {@code lines[yyyy-MM/TRADE/ACCOUNT]} for a
     *     non-USD line without an FX rate for its month and currency, and for a {@code VOL_CEU} line
     *     without {@code CAP_CEU} in the same month and trade
     */
    PlanVersionView confirm(long planVersionId, String actor);
}
