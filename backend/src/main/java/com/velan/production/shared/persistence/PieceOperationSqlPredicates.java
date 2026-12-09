package com.velan.production.shared.persistence;

/**
 * Shared SQL predicates for Phase 29 SUPERSEDED piece_operations and piece-scoped template steps.
 */
public final class PieceOperationSqlPredicates {

    public static final String NOT_SUPERSEDED_PO = "po.status <> 'SUPERSEDED'";
    public static final String NOT_SUPERSEDED_PREV_PO = "prev_po.status <> 'SUPERSEDED'";
    public static final String UNSCOPED_STEP_S = "s.scoped_piece_id IS NULL";
    public static final String UNSCOPED_STEP_SPTS = "spts.scoped_piece_id IS NULL";
    public static final String UNSCOPED_STEP_TS = "ts.scoped_piece_id IS NULL";
    public static final String UNSCOPED_STEP_DS = "ds.scoped_piece_id IS NULL";

    private PieceOperationSqlPredicates() {
    }
}
