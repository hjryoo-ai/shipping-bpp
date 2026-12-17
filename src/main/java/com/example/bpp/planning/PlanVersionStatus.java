package com.example.bpp.planning;

/**
 * The state of a plan version. {@code CONFIRMED} is terminal: the version and its lines never change
 * again (INV-P1). To change a confirmed plan, copy it to a new {@code DRAFT} version (INV-P8).
 */
public enum PlanVersionStatus {
    DRAFT,
    CONFIRMED
}
