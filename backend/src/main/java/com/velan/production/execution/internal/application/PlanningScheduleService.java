package com.velan.production.execution.internal.application;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.sql.Date;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import java.util.UUID;

@Service
public class PlanningScheduleService {

    private static final ZoneId IST_ZONE = ZoneId.of("Asia/Kolkata");
    private final NamedParameterJdbcTemplate jdbc;
    private final int defaultTargetDays;

    public PlanningScheduleService(NamedParameterJdbcTemplate jdbc) {
        this(jdbc, 1);
    }

    @Autowired
    public PlanningScheduleService(
            NamedParameterJdbcTemplate jdbc,
            @Value("${app.planning.default-target-days:1}") int defaultTargetDays) {
        this.jdbc = jdbc;
        this.defaultTargetDays = Math.max(1, defaultTargetDays);
    }

    @Transactional(readOnly = true)
    public List<ScheduleSlotItem> getScheduleView(LocalDate date) {
        LocalDate targetDate = date != null ? date : LocalDate.now(IST_ZONE);
        return jdbc.query("""
                SELECT po.scheduled_operator_id AS operator_id,
                       COALESCE(u.full_name, CAST(po.scheduled_operator_id AS text)) AS operator_name,
                       po.scheduled_machine_id AS machine_id,
                       COALESCE(m.name, 'Unassigned') AS machine_name,
                       o.name AS operation_name,
                       COUNT(*) AS piece_count
                FROM piece_operations po
                JOIN sc_product_template_steps s ON s.id = po.snapshot_step_id
                JOIN operations o ON o.id = s.operation_id
                LEFT JOIN users u ON u.id = po.scheduled_operator_id
                LEFT JOIN machines m ON m.id = po.scheduled_machine_id
                WHERE po.status IN ('READY', 'OPENED')
                  AND po.scheduled_at IS NOT NULL
                  AND DATE(po.scheduled_at AT TIME ZONE 'Asia/Kolkata') = :targetDate
                GROUP BY po.scheduled_operator_id, u.full_name, po.scheduled_machine_id, m.name, o.name
                ORDER BY operator_name ASC, machine_name ASC
                """, new MapSqlParameterSource("targetDate", Date.valueOf(targetDate)),
                (rs, i) -> new ScheduleSlotItem(
                        rs.getObject("operator_id", UUID.class),
                        rs.getString("operator_name"),
                        rs.getObject("machine_id", UUID.class),
                        rs.getString("machine_name"),
                        rs.getString("operation_name"),
                        rs.getInt("piece_count")
                ));
    }

    @Transactional(readOnly = true)
    public List<ScForecastItem> getForecast(int defaultMinutesPerOp, int dailyCapacityPieces) {
        LocalDate today = LocalDate.now(IST_ZONE);
        return jdbc.query("""
                SELECT sh.id AS sc_id,
                       sh.sc_number,
                       COALESCE(sp.product_name, '') AS product_name,
                       COUNT(po.id) AS remaining_ops,
                       COALESCE(SUM(COALESCE(o.target_days, :defaultTargetDays)), 0) AS total_target_days,
                       BOOL_AND(o.target_days IS NOT NULL AND o.target_days > 0) AS all_have_target_days,
                       BOOL_OR(po.waiting_room_entered_at IS NOT NULL
                           AND (DATE(po.waiting_room_entered_at AT TIME ZONE 'Asia/Kolkata') + COALESCE(o.target_days, :defaultTargetDays)) < :today) AS is_delayed
                FROM sc_headers sh
                JOIN pieces p ON p.sc_id = sh.id
                LEFT JOIN sc_products sp ON sp.id = p.sc_product_id
                JOIN piece_operations po ON po.piece_id = p.id
                JOIN sc_product_template_steps s ON s.id = po.snapshot_step_id
                JOIN operations o ON o.id = s.operation_id
                WHERE sh.status = 'ACTIVE'
                  AND po.status IN ('PENDING', 'WAITING', 'READY', 'OPENED')
                GROUP BY sh.id, sh.sc_number, sp.product_name
                ORDER BY sh.sc_number ASC, product_name ASC
                """, new MapSqlParameterSource()
                        .addValue("defaultTargetDays", defaultTargetDays)
                        .addValue("today", Date.valueOf(today)),
                (rs, i) -> {
                    int remainingOps = rs.getInt("remaining_ops");
                    int daysNeeded = Math.max(0, rs.getInt("total_target_days"));
                    String basis = rs.getBoolean("all_have_target_days") ? "TARGET_DAYS" : "DEFAULT";
                    return new ScForecastItem(
                            rs.getObject("sc_id", UUID.class),
                            rs.getString("sc_number"),
                            rs.getString("product_name"),
                            remainingOps,
                            daysNeeded,
                            today.plusDays(daysNeeded),
                            basis,
                            rs.getBoolean("is_delayed")
                    );
                });
    }

    public static int calculateRemainingDaysForOperation(
            Integer targetDays, int defaultTargetDays, Instant waitingRoomEnteredAt, LocalDate todayIst) {
        int effectiveTarget = targetDays != null && targetDays > 0 ? targetDays : Math.max(1, defaultTargetDays);
        if (waitingRoomEnteredAt == null) {
            return effectiveTarget;
        }
        LocalDate enteredDate = waitingRoomEnteredAt.atZone(IST_ZONE).toLocalDate();
        int elapsed = (int) java.time.temporal.ChronoUnit.DAYS.between(enteredDate, todayIst);
        return Math.max(0, effectiveTarget - elapsed);
    }

    @Transactional(readOnly = true)
    public List<CapacityLoadItem> getCapacity(LocalDate date, int dailyCapacityPieces) {
        LocalDate targetDate = date != null ? date : LocalDate.now(IST_ZONE);
        int cap = Math.max(1, dailyCapacityPieces);
        return jdbc.query("""
                SELECT po.scheduled_operator_id AS operator_id,
                       COALESCE(u.full_name, CAST(po.scheduled_operator_id AS text)) AS operator_name,
                       COUNT(*) AS scheduled_pieces
                FROM piece_operations po
                LEFT JOIN users u ON u.id = po.scheduled_operator_id
                WHERE po.status IN ('READY', 'OPENED')
                  AND po.scheduled_at IS NOT NULL
                  AND DATE(po.scheduled_at AT TIME ZONE 'Asia/Kolkata') = :targetDate
                GROUP BY po.scheduled_operator_id, u.full_name
                ORDER BY scheduled_pieces DESC
                """, new MapSqlParameterSource("targetDate", Date.valueOf(targetDate)),
                (rs, i) -> {
                    int scheduled = rs.getInt("scheduled_pieces");
                    return new CapacityLoadItem(
                            rs.getObject("operator_id", UUID.class),
                            rs.getString("operator_name"),
                            scheduled,
                            cap,
                            isOverCapacity(scheduled, cap)
                    );
                });
    }

    public static int calculateDaysNeeded(int remainingOps, int minutesPerOp, int dailyCapacityPieces) {
        if (remainingOps <= 0) {
            return 0;
        }
        int effectiveDaily = Math.max(1, dailyCapacityPieces);
        return (int) Math.ceil((double) remainingOps / effectiveDaily);
    }

    public static boolean isOverCapacity(int scheduledPieces, int dailyCapacityPieces) {
        return scheduledPieces > Math.max(1, dailyCapacityPieces);
    }

    public record ScheduleSlotItem(UUID operatorId, String operatorName, UUID machineId, String machineName, String operationName, int pieceCount) {}
    public record ScForecastItem(
            UUID scId,
            String scNumber,
            String productName,
            int remainingOps,
            int estimatedDays,
            LocalDate forecastCompletionDate,
            String basis,
            boolean delayed) {}
    public record CapacityLoadItem(UUID operatorId, String operatorName, int scheduledPieces, int dailyCapacityPieces, boolean overCapacity) {}
}
