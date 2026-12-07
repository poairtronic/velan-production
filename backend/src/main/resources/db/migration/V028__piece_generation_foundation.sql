-- Phase 19.2: Piece generation foundation
-- (preflight on pieces, widen serial_number to VARCHAR(255), add serial_no + unique (sc_product_id, serial_no),
--  add CANCELLED to chk_pieces_status, and add idx_piece_operations_sc_status)

-- 1. Preflight check: fail loudly if any pieces rows already exist
DO $$
DECLARE
    v_count BIGINT;
BEGIN
    SELECT COUNT(*) INTO v_count FROM pieces;
    IF v_count > 0 THEN
        RAISE EXCEPTION 'V028 preflight failed: pieces table must be empty before adding serial_no (found % rows)', v_count;
    END IF;
END $$;

-- 2. Widen pieces.serial_number to hold "<SC number>/<product name>/<NNN>" (up to 219+ chars)
ALTER TABLE pieces
    ALTER COLUMN serial_number TYPE VARCHAR(255);

-- 3. Add per-product sequential serial_no (1..N) and unique constraint (sc_product_id, serial_no)
ALTER TABLE pieces
    ADD COLUMN serial_no INT NOT NULL CHECK (serial_no >= 1);

ALTER TABLE pieces
    ADD CONSTRAINT uq_pieces_product_serial_no
        UNIQUE (sc_product_id, serial_no);

-- 4. Add CANCELLED to pieces.chk_pieces_status
ALTER TABLE pieces
    DROP CONSTRAINT chk_pieces_status,
    ADD CONSTRAINT chk_pieces_status
        CHECK (status IN (
            'CREATED',
            'AWAITING_MATERIAL',
            'IN_PRODUCTION',
            'ON_HOLD_QC_FAILED',
            'IN_PRODUCTION_REWORK',
            'IN_PRODUCTION_EXTRA_PROCESS',
            'COMPLETED',
            'SCRAPPED',
            'CANCELLED'
        ));

-- 5. Index piece_operations by (sc_id, status) for SC-wide cancel cascade and progress queries
CREATE INDEX idx_piece_operations_sc_status
    ON piece_operations (sc_id, status);
