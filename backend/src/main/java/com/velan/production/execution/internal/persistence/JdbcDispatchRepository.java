package com.velan.production.execution.internal.persistence;

import com.velan.production.execution.internal.application.DispatchRepository;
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
public class JdbcDispatchRepository implements DispatchRepository {

    private final JdbcTemplate jdbcTemplate;

    public JdbcDispatchRepository(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
    }

    @Autowired
    public JdbcDispatchRepository(ObjectProvider<JdbcTemplate> jdbcTemplateProvider) {
        this.jdbcTemplate = jdbcTemplateProvider != null ? jdbcTemplateProvider.getIfAvailable() : null;
    }

    @Override
    public Optional<ConfirmedPackingItemInfo> findConfirmedPackingItem(UUID scId, UUID packingItemId) {
        var rows = jdbcTemplate.query(
                """
                SELECT pi.id AS packing_item_id, pi.set_definition_id, pi.packed_set_qty
                FROM sc_packing_items pi
                JOIN sc_packing_records pr ON pr.id = pi.packing_id
                WHERE pr.sc_id = ?
                  AND pi.id = ?
                  AND pr.status = 'CONFIRMED'
                """,
                (rs, rowNum) -> new ConfirmedPackingItemInfo(
                        rs.getObject("packing_item_id", UUID.class),
                        rs.getObject("set_definition_id", UUID.class),
                        rs.getInt("packed_set_qty")
                ),
                scId,
                packingItemId
        );
        return rows.stream().findFirst();
    }

    @Override
    public int sumActiveDispatchedQtyForPackingItem(UUID packingItemId, UUID excludeDispatchId) {
        Integer sum = excludeDispatchId == null
                ? jdbcTemplate.queryForObject(
                        """
                        SELECT COALESCE(SUM(di.dispatched_set_qty), 0)
                        FROM sc_dispatch_items di
                        JOIN sc_dispatch_records dr ON dr.id = di.dispatch_id
                        WHERE di.packing_item_id = ?
                          AND dr.status IN ('DRAFT', 'CONFIRMED')
                        """,
                        Integer.class,
                        packingItemId)
                : jdbcTemplate.queryForObject(
                        """
                        SELECT COALESCE(SUM(di.dispatched_set_qty), 0)
                        FROM sc_dispatch_items di
                        JOIN sc_dispatch_records dr ON dr.id = di.dispatch_id
                        WHERE di.packing_item_id = ?
                          AND dr.status IN ('DRAFT', 'CONFIRMED')
                          AND dr.id <> ?
                        """,
                        Integer.class,
                        packingItemId,
                        excludeDispatchId);
        return sum == null ? 0 : sum;
    }

    @Override
    public UUID insertDispatchRecord(
            UUID scId,
            String dispatchNumber,
            String transporterName,
            String vehicleNumber,
            String deliveryAddress,
            Instant dispatchDate,
            String referenceDoc,
            UUID createdBy,
            Instant createdAt) {
        UUID id = UUID.randomUUID();
        jdbcTemplate.update(
                """
                INSERT INTO sc_dispatch_records (
                    id, sc_id, dispatch_number, status, transporter_name, vehicle_number,
                    delivery_address, dispatch_date, reference_doc, created_by, created_at
                ) VALUES (?, ?, ?, 'DRAFT', ?, ?, ?, ?, ?, ?, ?)
                """,
                id,
                scId,
                dispatchNumber,
                transporterName,
                vehicleNumber,
                deliveryAddress,
                dispatchDate == null ? null : Timestamp.from(dispatchDate),
                referenceDoc,
                createdBy,
                Timestamp.from(createdAt)
        );
        return id;
    }

    @Override
    public void insertDispatchItem(UUID dispatchId, UUID packingItemId, UUID setDefinitionId, int dispatchedSetQty) {
        jdbcTemplate.update(
                """
                INSERT INTO sc_dispatch_items (id, dispatch_id, packing_item_id, set_definition_id, dispatched_set_qty)
                VALUES (?, ?, ?, ?, ?)
                """,
                UUID.randomUUID(),
                dispatchId,
                packingItemId,
                setDefinitionId,
                dispatchedSetQty
        );
    }

    @Override
    public Optional<DispatchRecordRow> findAndLockDispatchRecord(UUID dispatchId) {
        var rows = jdbcTemplate.query(
                """
                SELECT id, sc_id, dispatch_number, status, transporter_name, vehicle_number,
                       delivery_address, dispatch_date, reference_doc, created_by, created_at,
                       confirmed_by, confirmed_at, version
                FROM sc_dispatch_records
                WHERE id = ?
                FOR UPDATE
                """,
                (rs, rowNum) -> mapRecord(rs),
                dispatchId
        );
        return rows.stream().findFirst();
    }

    @Override
    public List<DispatchRecordRow> findByScId(UUID scId) {
        return jdbcTemplate.query(
                """
                SELECT id, sc_id, dispatch_number, status, transporter_name, vehicle_number,
                       delivery_address, dispatch_date, reference_doc, created_by, created_at,
                       confirmed_by, confirmed_at, version
                FROM sc_dispatch_records
                WHERE sc_id = ?
                ORDER BY created_at DESC
                """,
                (rs, rowNum) -> mapRecord(rs),
                scId
        );
    }

    @Override
    public List<DispatchItemRow> findItemsByDispatchId(UUID dispatchId) {
        return jdbcTemplate.query(
                """
                SELECT id, dispatch_id, packing_item_id, set_definition_id, dispatched_set_qty
                FROM sc_dispatch_items
                WHERE dispatch_id = ?
                """,
                (rs, rowNum) -> new DispatchItemRow(
                        rs.getObject("id", UUID.class),
                        rs.getObject("dispatch_id", UUID.class),
                        rs.getObject("packing_item_id", UUID.class),
                        rs.getObject("set_definition_id", UUID.class),
                        rs.getInt("dispatched_set_qty")
                ),
                dispatchId
        );
    }

    @Override
    public boolean confirmDispatchRecord(UUID dispatchId, UUID confirmedBy, Instant confirmedAt, long expectedVersion) {
        int updated = jdbcTemplate.update(
                """
                UPDATE sc_dispatch_records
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
                dispatchId,
                expectedVersion
        );
        return updated == 1;
    }

    @Override
    public boolean areAllScSetsConfirmedDispatched(UUID scId) {
        Integer incompleteCount = jdbcTemplate.queryForObject(
                """
                SELECT COUNT(*)
                FROM sc_set_definitions sd
                WHERE sd.sc_id = ?
                  AND sd.ordered_set_qty > COALESCE((
                      SELECT SUM(di.dispatched_set_qty)
                      FROM sc_dispatch_items di
                      JOIN sc_dispatch_records dr ON dr.id = di.dispatch_id
                      WHERE di.set_definition_id = sd.id
                        AND dr.status = 'CONFIRMED'
                  ), 0)
                """,
                Integer.class,
                scId
        );
        return incompleteCount != null && incompleteCount == 0;
    }

    private static DispatchRecordRow mapRecord(java.sql.ResultSet rs) throws java.sql.SQLException {
        Timestamp dispatchTs = rs.getTimestamp("dispatch_date");
        Timestamp confirmedTs = rs.getTimestamp("confirmed_at");
        return new DispatchRecordRow(
                rs.getObject("id", UUID.class),
                rs.getObject("sc_id", UUID.class),
                rs.getString("dispatch_number"),
                rs.getString("status"),
                rs.getString("transporter_name"),
                rs.getString("vehicle_number"),
                rs.getString("delivery_address"),
                dispatchTs == null ? null : dispatchTs.toInstant(),
                rs.getString("reference_doc"),
                rs.getObject("created_by", UUID.class),
                rs.getTimestamp("created_at").toInstant(),
                rs.getObject("confirmed_by", UUID.class),
                confirmedTs == null ? null : confirmedTs.toInstant(),
                rs.getLong("version")
        );
    }
}
