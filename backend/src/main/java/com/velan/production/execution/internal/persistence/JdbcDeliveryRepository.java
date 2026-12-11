package com.velan.production.execution.internal.persistence;

import com.velan.production.execution.internal.application.DeliveryRepository;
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
public class JdbcDeliveryRepository implements DeliveryRepository {

    private final JdbcTemplate jdbcTemplate;

    public JdbcDeliveryRepository(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
    }

    @Autowired
    public JdbcDeliveryRepository(ObjectProvider<JdbcTemplate> jdbcTemplateProvider) {
        this.jdbcTemplate = jdbcTemplateProvider != null ? jdbcTemplateProvider.getIfAvailable() : null;
    }

    @Override
    public Optional<ConfirmedDispatchItemInfo> findConfirmedDispatchItem(UUID scId, UUID dispatchItemId) {
        var rows = jdbcTemplate.query(
                """
                SELECT di.id AS dispatch_item_id, di.set_definition_id, di.dispatched_set_qty
                FROM sc_dispatch_items di
                JOIN sc_dispatch_records dr ON dr.id = di.dispatch_id
                WHERE dr.sc_id = ?
                  AND di.id = ?
                  AND dr.status = 'CONFIRMED'
                """,
                (rs, rowNum) -> new ConfirmedDispatchItemInfo(
                        rs.getObject("dispatch_item_id", UUID.class),
                        rs.getObject("set_definition_id", UUID.class),
                        rs.getInt("dispatched_set_qty")
                ),
                scId,
                dispatchItemId
        );
        return rows.stream().findFirst();
    }

    @Override
    public int sumActiveDeliveredQtyForDispatchItem(UUID dispatchItemId, UUID excludeDeliveryId) {
        Integer sum = excludeDeliveryId == null
                ? jdbcTemplate.queryForObject(
                        """
                        SELECT COALESCE(SUM(li.delivered_set_qty), 0)
                        FROM sc_delivery_items li
                        JOIN sc_delivery_records lr ON lr.id = li.delivery_id
                        WHERE li.dispatch_item_id = ?
                          AND lr.status IN ('DRAFT', 'CONFIRMED')
                        """,
                        Integer.class,
                        dispatchItemId)
                : jdbcTemplate.queryForObject(
                        """
                        SELECT COALESCE(SUM(li.delivered_set_qty), 0)
                        FROM sc_delivery_items li
                        JOIN sc_delivery_records lr ON lr.id = li.delivery_id
                        WHERE li.dispatch_item_id = ?
                          AND lr.status IN ('DRAFT', 'CONFIRMED')
                          AND lr.id <> ?
                        """,
                        Integer.class,
                        dispatchItemId,
                        excludeDeliveryId);
        return sum == null ? 0 : sum;
    }

    @Override
    public UUID insertDeliveryRecord(
            UUID scId,
            String deliveryNumber,
            String receiverName,
            Instant receivedAt,
            String deliveryReference,
            String remarks,
            UUID createdBy,
            Instant createdAt) {
        UUID id = UUID.randomUUID();
        jdbcTemplate.update(
                """
                INSERT INTO sc_delivery_records (
                    id, sc_id, delivery_number, status, receiver_name, received_at,
                    delivery_reference, remarks, created_by, created_at
                ) VALUES (?, ?, ?, 'DRAFT', ?, ?, ?, ?, ?, ?)
                """,
                id,
                scId,
                deliveryNumber,
                receiverName,
                receivedAt == null ? null : Timestamp.from(receivedAt),
                deliveryReference,
                remarks,
                createdBy,
                Timestamp.from(createdAt)
        );
        return id;
    }

    @Override
    public void insertDeliveryItem(UUID deliveryId, UUID dispatchItemId, UUID setDefinitionId, int deliveredSetQty) {
        jdbcTemplate.update(
                """
                INSERT INTO sc_delivery_items (id, delivery_id, dispatch_item_id, set_definition_id, delivered_set_qty)
                VALUES (?, ?, ?, ?, ?)
                """,
                UUID.randomUUID(),
                deliveryId,
                dispatchItemId,
                setDefinitionId,
                deliveredSetQty
        );
    }

    @Override
    public Optional<DeliveryRecordRow> findAndLockDeliveryRecord(UUID deliveryId) {
        var rows = jdbcTemplate.query(
                """
                SELECT id, sc_id, delivery_number, status, receiver_name, received_at,
                       delivery_reference, remarks, created_by, created_at,
                       confirmed_by, confirmed_at, version
                FROM sc_delivery_records
                WHERE id = ?
                FOR UPDATE
                """,
                (rs, rowNum) -> mapRecord(rs),
                deliveryId
        );
        return rows.stream().findFirst();
    }

    @Override
    public List<DeliveryRecordRow> findByScId(UUID scId) {
        return jdbcTemplate.query(
                """
                SELECT id, sc_id, delivery_number, status, receiver_name, received_at,
                       delivery_reference, remarks, created_by, created_at,
                       confirmed_by, confirmed_at, version
                FROM sc_delivery_records
                WHERE sc_id = ?
                ORDER BY created_at DESC
                """,
                (rs, rowNum) -> mapRecord(rs),
                scId
        );
    }

    @Override
    public List<DeliveryItemRow> findItemsByDeliveryId(UUID deliveryId) {
        return jdbcTemplate.query(
                """
                SELECT id, delivery_id, dispatch_item_id, set_definition_id, delivered_set_qty
                FROM sc_delivery_items
                WHERE delivery_id = ?
                """,
                (rs, rowNum) -> new DeliveryItemRow(
                        rs.getObject("id", UUID.class),
                        rs.getObject("delivery_id", UUID.class),
                        rs.getObject("dispatch_item_id", UUID.class),
                        rs.getObject("set_definition_id", UUID.class),
                        rs.getInt("delivered_set_qty")
                ),
                deliveryId
        );
    }

    @Override
    public boolean confirmDeliveryRecord(UUID deliveryId, UUID confirmedBy, Instant confirmedAt, long expectedVersion) {
        int updated = jdbcTemplate.update(
                """
                UPDATE sc_delivery_records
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
                deliveryId,
                expectedVersion
        );
        return updated == 1;
    }

    @Override
    public boolean cancelDeliveryRecord(UUID deliveryId, long expectedVersion) {
        int updated = jdbcTemplate.update(
                """
                UPDATE sc_delivery_records
                SET status = 'CANCELLED',
                    version = version + 1
                WHERE id = ?
                  AND version = ?
                  AND status = 'DRAFT'
                """,
                deliveryId,
                expectedVersion
        );
        return updated == 1;
    }

    @Override
    public boolean areAllScSetsConfirmedDelivered(UUID scId) {
        Integer incompleteCount = jdbcTemplate.queryForObject(
                """
                SELECT COUNT(*)
                FROM sc_set_definitions sd
                WHERE sd.sc_id = ?
                  AND sd.ordered_set_qty > COALESCE((
                      SELECT SUM(li.delivered_set_qty)
                      FROM sc_delivery_items li
                      JOIN sc_delivery_records lr ON lr.id = li.delivery_id
                      WHERE li.set_definition_id = sd.id
                        AND lr.status = 'CONFIRMED'
                  ), 0)
                """,
                Integer.class,
                scId
        );
        return incompleteCount != null && incompleteCount == 0;
    }

    private static DeliveryRecordRow mapRecord(java.sql.ResultSet rs) throws java.sql.SQLException {
        Timestamp receivedTs = rs.getTimestamp("received_at");
        Timestamp confirmedTs = rs.getTimestamp("confirmed_at");
        return new DeliveryRecordRow(
                rs.getObject("id", UUID.class),
                rs.getObject("sc_id", UUID.class),
                rs.getString("delivery_number"),
                rs.getString("status"),
                rs.getString("receiver_name"),
                receivedTs == null ? null : receivedTs.toInstant(),
                rs.getString("delivery_reference"),
                rs.getString("remarks"),
                rs.getObject("created_by", UUID.class),
                rs.getTimestamp("created_at").toInstant(),
                rs.getObject("confirmed_by", UUID.class),
                confirmedTs == null ? null : confirmedTs.toInstant(),
                rs.getLong("version")
        );
    }
}
