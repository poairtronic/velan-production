package com.velan.production.engineering.internal.infrastructure;

import com.velan.production.engineering.internal.domain.OperationChecklistRecord;
import com.velan.production.engineering.internal.domain.OperationLinkRepository;
import com.velan.production.engineering.internal.domain.OperationMachineRecord;
import com.velan.production.engineering.internal.domain.OperationParameterRecord;
import com.velan.production.engineering.internal.domain.ParameterDataType;
import com.velan.production.engineering.internal.domain.ParameterKind;
import com.velan.production.shared.persistence.MasterDataQuerySupport;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Repository;

@Repository
public class JdbcOperationLinkRepository implements OperationLinkRepository {

    private static final RowMapper<OperationChecklistRecord> CHECKLIST_MAPPER = (rs, rowNum) -> new OperationChecklistRecord(
            MasterDataQuerySupport.readUuid(rs, "id"),
            MasterDataQuerySupport.readUuid(rs, "operation_id"),
            MasterDataQuerySupport.readUuid(rs, "checklist_id"),
            rs.getString("code"),
            rs.getString("name"),
            rs.getInt("position"),
            rs.getLong("parameter_count"),
            rs.getBoolean("active"));

    private static final RowMapper<OperationParameterRecord> PARAM_MAPPER = (rs, rowNum) -> new OperationParameterRecord(
            MasterDataQuerySupport.readUuid(rs, "id"),
            MasterDataQuerySupport.readUuid(rs, "operation_id"),
            MasterDataQuerySupport.readUuid(rs, "parameter_id"),
            rs.getString("code"),
            rs.getString("name"),
            ParameterKind.valueOf(rs.getString("kind")),
            ParameterDataType.valueOf(rs.getString("data_type")),
            rs.getString("unit"),
            rs.getInt("position"),
            rs.getBoolean("active"));

    private static final RowMapper<OperationMachineRecord> MACHINE_MAPPER = (rs, rowNum) -> new OperationMachineRecord(
            MasterDataQuerySupport.readUuid(rs, "id"),
            MasterDataQuerySupport.readUuid(rs, "operation_id"),
            MasterDataQuerySupport.readUuid(rs, "machine_id"),
            rs.getString("code"),
            rs.getString("name"),
            MasterDataQuerySupport.readUuid(rs, "section_id"),
            rs.getString("section_name"),
            rs.getBoolean("active"));

    private final JdbcTemplate jdbcTemplate;

    public JdbcOperationLinkRepository(ObjectProvider<JdbcTemplate> jdbcTemplateProvider) {
        this.jdbcTemplate = jdbcTemplateProvider.getIfAvailable();
    }

    @Override
    public List<OperationChecklistRecord> findChecklists(UUID operationId) {
        if (jdbcTemplate == null || operationId == null) {
            return List.of();
        }
        return jdbcTemplate.query(
                "SELECT oc.id, oc.operation_id, oc.checklist_id, c.code, c.name, oc.position, "
                        + "COALESCE(cp.cnt, 0) AS parameter_count, c.active "
                        + "FROM operation_checklists oc "
                        + "JOIN checklists c ON c.id = oc.checklist_id "
                        + "LEFT JOIN (SELECT checklist_id, COUNT(*) AS cnt FROM checklist_parameters GROUP BY checklist_id) cp "
                        + "ON cp.checklist_id = c.id "
                        + "WHERE oc.operation_id = ? ORDER BY oc.position ASC, oc.id ASC",
                CHECKLIST_MAPPER,
                operationId);
    }

    @Override
    public Optional<OperationChecklistRecord> findChecklistLink(UUID operationId, UUID checklistId) {
        if (jdbcTemplate == null || operationId == null || checklistId == null) {
            return Optional.empty();
        }
        List<OperationChecklistRecord> rows = jdbcTemplate.query(
                "SELECT oc.id, oc.operation_id, oc.checklist_id, c.code, c.name, oc.position, "
                        + "COALESCE(cp.cnt, 0) AS parameter_count, c.active "
                        + "FROM operation_checklists oc "
                        + "JOIN checklists c ON c.id = oc.checklist_id "
                        + "LEFT JOIN (SELECT checklist_id, COUNT(*) AS cnt FROM checklist_parameters GROUP BY checklist_id) cp "
                        + "ON cp.checklist_id = c.id "
                        + "WHERE oc.operation_id = ? AND oc.checklist_id = ?",
                CHECKLIST_MAPPER,
                operationId, checklistId);
        return rows.stream().findFirst();
    }

    @Override
    public int maxChecklistPosition(UUID operationId) {
        Integer max = jdbcTemplate.queryForObject(
                "SELECT COALESCE(MAX(position), 0) FROM operation_checklists WHERE operation_id = ?",
                Integer.class, operationId);
        return max == null ? 0 : max;
    }

    @Override
    public OperationChecklistRecord insertChecklist(UUID id, UUID operationId, UUID checklistId, int position) {
        jdbcTemplate.update(
                "INSERT INTO operation_checklists (id, operation_id, checklist_id, position) VALUES (?, ?, ?, ?)",
                id, operationId, checklistId, position);
        return findChecklistLink(operationId, checklistId).orElseThrow();
    }

    @Override
    public void deleteChecklistAndCompact(UUID operationId, UUID checklistId) {
        jdbcTemplate.update(
                "DELETE FROM operation_checklists WHERE operation_id = ? AND checklist_id = ?",
                operationId, checklistId);
        List<UUID> remaining = jdbcTemplate.queryForList(
                "SELECT checklist_id FROM operation_checklists WHERE operation_id = ? ORDER BY position ASC, id ASC",
                UUID.class, operationId);
        if (!remaining.isEmpty()) {
            reorderChecklists(operationId, remaining);
        }
    }

    @Override
    public void reorderChecklists(UUID operationId, List<UUID> orderedChecklistIds) {
        jdbcTemplate.update(
                "UPDATE operation_checklists SET position = position + 1000000 WHERE operation_id = ?",
                operationId);
        for (int i = 0; i < orderedChecklistIds.size(); i++) {
            jdbcTemplate.update(
                    "UPDATE operation_checklists SET position = ? WHERE operation_id = ? AND checklist_id = ?",
                    i + 1, operationId, orderedChecklistIds.get(i));
        }
    }

    @Override
    public List<OperationParameterRecord> findParameters(UUID operationId) {
        if (jdbcTemplate == null || operationId == null) {
            return List.of();
        }
        return jdbcTemplate.query(
                "SELECT op.id, op.operation_id, op.parameter_id, p.code, p.name, p.kind, p.data_type, "
                        + "p.unit, op.position, p.active "
                        + "FROM operation_parameters op "
                        + "JOIN parameters p ON p.id = op.parameter_id "
                        + "WHERE op.operation_id = ? ORDER BY op.position ASC, op.id ASC",
                PARAM_MAPPER,
                operationId);
    }

    @Override
    public Optional<OperationParameterRecord> findParameterLink(UUID operationId, UUID parameterId) {
        if (jdbcTemplate == null || operationId == null || parameterId == null) {
            return Optional.empty();
        }
        List<OperationParameterRecord> rows = jdbcTemplate.query(
                "SELECT op.id, op.operation_id, op.parameter_id, p.code, p.name, p.kind, p.data_type, "
                        + "p.unit, op.position, p.active "
                        + "FROM operation_parameters op "
                        + "JOIN parameters p ON p.id = op.parameter_id "
                        + "WHERE op.operation_id = ? AND op.parameter_id = ?",
                PARAM_MAPPER,
                operationId, parameterId);
        return rows.stream().findFirst();
    }

    @Override
    public int maxParameterPosition(UUID operationId) {
        Integer max = jdbcTemplate.queryForObject(
                "SELECT COALESCE(MAX(position), 0) FROM operation_parameters WHERE operation_id = ?",
                Integer.class, operationId);
        return max == null ? 0 : max;
    }

    @Override
    public OperationParameterRecord insertParameter(UUID id, UUID operationId, UUID parameterId, int position) {
        jdbcTemplate.update(
                "INSERT INTO operation_parameters (id, operation_id, parameter_id, position) VALUES (?, ?, ?, ?)",
                id, operationId, parameterId, position);
        return findParameterLink(operationId, parameterId).orElseThrow();
    }

    @Override
    public void deleteParameterAndCompact(UUID operationId, UUID parameterId) {
        jdbcTemplate.update(
                "DELETE FROM operation_parameters WHERE operation_id = ? AND parameter_id = ?",
                operationId, parameterId);
        List<UUID> remaining = jdbcTemplate.queryForList(
                "SELECT parameter_id FROM operation_parameters WHERE operation_id = ? ORDER BY position ASC, id ASC",
                UUID.class, operationId);
        if (!remaining.isEmpty()) {
            reorderParameters(operationId, remaining);
        }
    }

    @Override
    public void reorderParameters(UUID operationId, List<UUID> orderedParameterIds) {
        jdbcTemplate.update(
                "UPDATE operation_parameters SET position = position + 1000000 WHERE operation_id = ?",
                operationId);
        for (int i = 0; i < orderedParameterIds.size(); i++) {
            jdbcTemplate.update(
                    "UPDATE operation_parameters SET position = ? WHERE operation_id = ? AND parameter_id = ?",
                    i + 1, operationId, orderedParameterIds.get(i));
        }
    }

    @Override
    public Set<UUID> findEffectiveParameterIds(UUID operationId) {
        if (jdbcTemplate == null || operationId == null) {
            return Set.of();
        }
        List<UUID> ids = jdbcTemplate.queryForList(
                "SELECT parameter_id FROM operation_parameters WHERE operation_id = ? "
                        + "UNION "
                        + "SELECT cp.parameter_id FROM operation_checklists oc "
                        + "JOIN checklist_parameters cp ON cp.checklist_id = oc.checklist_id "
                        + "WHERE oc.operation_id = ?",
                UUID.class,
                operationId, operationId);
        return new HashSet<>(ids);
    }

    @Override
    public List<OperationMachineRecord> findMachines(UUID operationId) {
        if (jdbcTemplate == null || operationId == null) {
            return List.of();
        }
        return jdbcTemplate.query(
                "SELECT om.id, om.operation_id, om.machine_id, m.code, m.name, m.section_id, s.name AS section_name, m.active "
                        + "FROM operation_machines om "
                        + "JOIN machines m ON m.id = om.machine_id "
                        + "LEFT JOIN sections s ON s.id = m.section_id "
                        + "WHERE om.operation_id = ? ORDER BY m.code ASC, m.id ASC",
                MACHINE_MAPPER,
                operationId);
    }

    @Override
    public Optional<OperationMachineRecord> findMachineLink(UUID operationId, UUID machineId) {
        if (jdbcTemplate == null || operationId == null || machineId == null) {
            return Optional.empty();
        }
        List<OperationMachineRecord> rows = jdbcTemplate.query(
                "SELECT om.id, om.operation_id, om.machine_id, m.code, m.name, m.section_id, s.name AS section_name, m.active "
                        + "FROM operation_machines om "
                        + "JOIN machines m ON m.id = om.machine_id "
                        + "LEFT JOIN sections s ON s.id = m.section_id "
                        + "WHERE om.operation_id = ? AND om.machine_id = ?",
                MACHINE_MAPPER,
                operationId, machineId);
        return rows.stream().findFirst();
    }

    @Override
    public Optional<MachineSummary> findMachineSummary(UUID machineId) {
        if (jdbcTemplate == null || machineId == null) {
            return Optional.empty();
        }
        List<MachineSummary> rows = jdbcTemplate.query(
                "SELECT id, section_id, active FROM machines WHERE id = ?",
                (rs, rowNum) -> new MachineSummary(
                        MasterDataQuerySupport.readUuid(rs, "id"),
                        MasterDataQuerySupport.readUuid(rs, "section_id"),
                        rs.getBoolean("active")),
                machineId);
        return rows.stream().findFirst();
    }

    @Override
    public OperationMachineRecord insertMachine(UUID id, UUID operationId, UUID machineId) {
        jdbcTemplate.update(
                "INSERT INTO operation_machines (id, operation_id, machine_id) VALUES (?, ?, ?)",
                id, operationId, machineId);
        return findMachineLink(operationId, machineId).orElseThrow();
    }

    @Override
    public void deleteMachine(UUID operationId, UUID machineId) {
        jdbcTemplate.update(
                "DELETE FROM operation_machines WHERE operation_id = ? AND machine_id = ?",
                operationId, machineId);
    }
}
