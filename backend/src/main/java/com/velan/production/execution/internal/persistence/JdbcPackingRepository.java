package com.velan.production.execution.internal.persistence;

import com.velan.production.execution.internal.application.PackingRepository;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

@Repository
public class JdbcPackingRepository implements PackingRepository {

    private final JdbcTemplate jdbcTemplate;

    public JdbcPackingRepository(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
    }

    @Autowired
    public JdbcPackingRepository(ObjectProvider<JdbcTemplate> jdbcTemplateProvider) {
        this.jdbcTemplate = jdbcTemplateProvider != null ? jdbcTemplateProvider.getIfAvailable() : null;
    }

    @Override
    public UUID insertPackingRecord(UUID scId, String packingNumber, UUID createdBy, Instant createdAt) {
        UUID id = UUID.randomUUID();
        jdbcTemplate.update(
                """
                INSERT INTO sc_packing_records (id, sc_id, packing_number, status, created_by, created_at)
                VALUES (?, ?, ?, 'DRAFT', ?, ?)
                """,
                id,
                scId,
                packingNumber,
                createdBy,
                Timestamp.from(createdAt)
        );
        return id;
    }

    @Override
    public void insertPackingItem(UUID packingId, UUID setDefinitionId, int packedSetQty) {
        jdbcTemplate.update(
                """
                INSERT INTO sc_packing_items (id, packing_id, set_definition_id, packed_set_qty)
                VALUES (?, ?, ?, ?)
                """,
                UUID.randomUUID(),
                packingId,
                setDefinitionId,
                packedSetQty
        );
    }

    @Override
    public Optional<PackingRecordRow> findAndLockPackingRecord(UUID packingId) {
        var rows = jdbcTemplate.query(
                """
                SELECT id, sc_id, packing_number, status, created_by, created_at, confirmed_by, confirmed_at, version
                FROM sc_packing_records
                WHERE id = ?
                FOR UPDATE
                """,
                (rs, rowNum) -> mapRecord(rs),
                packingId
        );
        return rows.stream().findFirst();
    }

    @Override
    public List<PackingRecordRow> findByScId(UUID scId) {
        return jdbcTemplate.query(
                """
                SELECT id, sc_id, packing_number, status, created_by, created_at, confirmed_by, confirmed_at, version
                FROM sc_packing_records
                WHERE sc_id = ?
                ORDER BY created_at DESC
                """,
                (rs, rowNum) -> mapRecord(rs),
                scId
        );
    }

    @Override
    public List<PackingItemRow> findItemsByPackingId(UUID packingId) {
        return jdbcTemplate.query(
                """
                SELECT id, packing_id, set_definition_id, packed_set_qty
                FROM sc_packing_items
                WHERE packing_id = ?
                """,
                (rs, rowNum) -> new PackingItemRow(
                        rs.getObject("id", UUID.class),
                        rs.getObject("packing_id", UUID.class),
                        rs.getObject("set_definition_id", UUID.class),
                        rs.getInt("packed_set_qty")
                ),
                packingId
        );
    }

    @Override
    public int findCompletedSetQty(UUID scId, UUID setDefinitionId) {
        Integer qty = jdbcTemplate.queryForObject(
                "SELECT completed_set_qty FROM sc_set_definitions WHERE id = ? AND sc_id = ?",
                Integer.class,
                setDefinitionId,
                scId
        );
        return qty == null ? 0 : qty;
    }

    @Override
    public int sumActivePackedQtyForSet(UUID setDefinitionId, UUID excludePackingId) {
        Integer sum = excludePackingId == null
                ? jdbcTemplate.queryForObject(
                        """
                        SELECT COALESCE(SUM(pi.packed_set_qty), 0)
                        FROM sc_packing_items pi
                        JOIN sc_packing_records pr ON pr.id = pi.packing_id
                        WHERE pi.set_definition_id = ?
                          AND pr.status IN ('DRAFT', 'CONFIRMED')
                        """,
                        Integer.class,
                        setDefinitionId)
                : jdbcTemplate.queryForObject(
                        """
                        SELECT COALESCE(SUM(pi.packed_set_qty), 0)
                        FROM sc_packing_items pi
                        JOIN sc_packing_records pr ON pr.id = pi.packing_id
                        WHERE pi.set_definition_id = ?
                          AND pr.status IN ('DRAFT', 'CONFIRMED')
                          AND pr.id <> ?
                        """,
                        Integer.class,
                        setDefinitionId,
                        excludePackingId);
        return sum == null ? 0 : sum;
    }

    @Override
    public boolean confirmPackingRecord(UUID packingId, UUID confirmedBy, Instant confirmedAt, long expectedVersion) {
        int updated = jdbcTemplate.update(
                """
                UPDATE sc_packing_records
                SET status = 'CONFIRMED',
                    confirmed_by = ?,
                    confirmed_at = ?,
                    version = version + 1
                WHERE id = ?
                  AND version = ?
                  AND status = 'DRAFT'
                """,
                confirmedBy,
                Timestamp.from(confirmedAt),
                packingId,
                expectedVersion
        );
        return updated == 1;
    }

    @Override
    public boolean areAllScSetsConfirmedPacked(UUID scId) {
        Integer incompleteCount = jdbcTemplate.queryForObject(
                """
                SELECT COUNT(*)
                FROM sc_set_definitions sd
                WHERE sd.sc_id = ?
                  AND sd.ordered_set_qty > COALESCE((
                      SELECT SUM(pi.packed_set_qty)
                      FROM sc_packing_items pi
                      JOIN sc_packing_records pr ON pr.id = pi.packing_id
                      WHERE pi.set_definition_id = sd.id
                        AND pr.status = 'CONFIRMED'
                  ), 0)
                """,
                Integer.class,
                scId
        );
        return incompleteCount != null && incompleteCount == 0;
    }

    private static PackingRecordRow mapRecord(java.sql.ResultSet rs) throws java.sql.SQLException {
        Timestamp confirmedTs = rs.getTimestamp("confirmed_at");
        return new PackingRecordRow(
                rs.getObject("id", UUID.class),
                rs.getObject("sc_id", UUID.class),
                rs.getString("packing_number"),
                rs.getString("status"),
                rs.getObject("created_by", UUID.class),
                rs.getTimestamp("created_at").toInstant(),
                rs.getObject("confirmed_by", UUID.class),
                confirmedTs == null ? null : confirmedTs.toInstant(),
                rs.getLong("version")
        );
    }
}
