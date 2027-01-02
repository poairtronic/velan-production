package com.velan.production.vendor.internal.infrastructure;

import com.velan.production.vendor.api.VendorDcDtos.InwardReceiptItemResponse;
import com.velan.production.vendor.api.VendorDcDtos.InwardReceiptResponse;
import com.velan.production.vendor.internal.domain.InwardCommand.InwardReceiptItemInput;
import com.velan.production.vendor.internal.domain.InwardCommand.InwardReceiptMetadata;
import com.velan.production.vendor.internal.domain.InwardReceiptCondition;
import java.sql.Date;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

@Repository
public class InwardReceiptRepository {

    private final JdbcTemplate jdbc;

    @Autowired
    public InwardReceiptRepository(ObjectProvider<JdbcTemplate> jdbcProvider) {
        this.jdbc = jdbcProvider != null ? jdbcProvider.getIfAvailable() : null;
    }

    public InwardReceiptRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public UUID recordReceipt(
            UUID dcId,
            List<UUID> pieceIds,
            InwardReceiptMetadata metadata,
            UUID actorId,
            Instant now) {
        if (jdbc == null || metadata == null || pieceIds == null || pieceIds.isEmpty()) {
            return null;
        }
        UUID receiptId = UUID.randomUUID();
        String challan = metadata.vendorChallanNumber().trim();
        String remarks = metadata.conditionRemarks() != null && !metadata.conditionRemarks().isBlank()
                ? metadata.conditionRemarks().trim()
                : null;
        String gateRef = metadata.carrierOrGateEntryRef() != null && !metadata.carrierOrGateEntryRef().isBlank()
                ? metadata.carrierOrGateEntryRef().trim()
                : null;

        jdbc.update("""
                INSERT INTO vendor_return_inward_receipts (
                    id, vendor_dc_tracker_id, vendor_challan_number, received_date,
                    receipt_condition, condition_remarks, carrier_gate_ref,
                    piece_count, received_by, received_at
                ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                """,
                receiptId,
                dcId,
                challan,
                Date.valueOf(metadata.receivedDate()),
                metadata.receiptCondition().name(),
                remarks,
                gateRef,
                pieceIds.size(),
                actorId,
                Timestamp.from(now));

        Map<UUID, InwardReceiptItemInput> overrides = new HashMap<>();
        if (metadata.itemOverrides() != null) {
            for (InwardReceiptItemInput item : metadata.itemOverrides()) {
                if (item != null && item.pieceId() != null) {
                    overrides.put(item.pieceId(), item);
                }
            }
        }

        for (UUID pieceId : pieceIds) {
            InwardReceiptItemInput ov = overrides.get(pieceId);
            InwardReceiptCondition cond = ov != null && ov.pieceCondition() != null
                    ? ov.pieceCondition()
                    : metadata.receiptCondition();
            String pieceRemarks = ov != null && ov.pieceRemarks() != null && !ov.pieceRemarks().isBlank()
                    ? ov.pieceRemarks().trim()
                    : (cond == metadata.receiptCondition() ? remarks : null);

            jdbc.update("""
                    INSERT INTO vendor_return_inward_receipt_items (
                        receipt_id, piece_id, piece_condition, piece_remarks
                    ) VALUES (?, ?, ?, ?)
                    """,
                    receiptId,
                    pieceId,
                    cond.name(),
                    pieceRemarks);
        }

        return receiptId;
    }

    public List<InwardReceiptResponse> listByDcId(UUID dcId) {
        if (jdbc == null || dcId == null) {
            return List.of();
        }
        Map<UUID, InwardReceiptResponse> receipts = new LinkedHashMap<>();
        Map<UUID, List<InwardReceiptItemResponse>> itemsByReceipt = new HashMap<>();

        jdbc.query("""
                SELECT r.id, r.vendor_dc_tracker_id, r.vendor_challan_number, r.received_date,
                       r.receipt_condition, r.condition_remarks, r.carrier_gate_ref,
                       r.piece_count, r.received_by, u.full_name AS received_by_name, r.received_at
                FROM vendor_return_inward_receipts r
                LEFT JOIN users u ON u.id = r.received_by
                WHERE r.vendor_dc_tracker_id = ?
                ORDER BY r.received_at DESC
                """, rs -> {
            UUID id = rs.getObject("id", UUID.class);
            itemsByReceipt.put(id, new ArrayList<>());
            receipts.put(id, new InwardReceiptResponse(
                    id,
                    rs.getObject("vendor_dc_tracker_id", UUID.class),
                    rs.getString("vendor_challan_number"),
                    rs.getDate("received_date").toLocalDate(),
                    rs.getString("receipt_condition"),
                    rs.getString("condition_remarks"),
                    rs.getString("carrier_gate_ref"),
                    rs.getInt("piece_count"),
                    rs.getObject("received_by", UUID.class),
                    rs.getString("received_by_name"),
                    rs.getTimestamp("received_at").toInstant(),
                    itemsByReceipt.get(id)));
        }, dcId);

        if (receipts.isEmpty()) {
            return List.of();
        }

        jdbc.query("""
                SELECT i.receipt_id, i.piece_id, p.serial_number, i.piece_condition, i.piece_remarks
                FROM vendor_return_inward_receipt_items i
                JOIN vendor_return_inward_receipts r ON r.id = i.receipt_id
                LEFT JOIN pieces p ON p.id = i.piece_id
                WHERE r.vendor_dc_tracker_id = ?
                ORDER BY p.serial_number ASC
                """, rs -> {
            UUID receiptId = rs.getObject("receipt_id", UUID.class);
            List<InwardReceiptItemResponse> list = itemsByReceipt.get(receiptId);
            if (list != null) {
                list.add(new InwardReceiptItemResponse(
                        rs.getObject("piece_id", UUID.class),
                        rs.getString("serial_number"),
                        rs.getString("piece_condition"),
                        rs.getString("piece_remarks")));
            }
        }, dcId);

        return new ArrayList<>(receipts.values());
    }
}
