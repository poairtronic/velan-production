package com.velan.production.engineering.internal.infrastructure;

import com.velan.production.engineering.internal.domain.ChecklistParameterRecord;
import com.velan.production.engineering.internal.domain.ChecklistParameterRepository;
import com.velan.production.engineering.internal.domain.ParameterDataType;
import com.velan.production.engineering.internal.domain.ParameterKind;
import com.velan.production.shared.persistence.MasterDataQuerySupport;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Repository;

@Repository
public class JdbcChecklistParameterRepository implements ChecklistParameterRepository {

    private static final String SELECT_JOIN =
            "SELECT cp.id, cp.checklist_id, cp.parameter_id, p.code, p.name, p.kind, p.data_type, "
                    + "p.unit, cp.position, p.active "
                    + "FROM checklist_parameters cp "
                    + "JOIN parameters p ON p.id = cp.parameter_id";

    private static final RowMapper<ChecklistParameterRecord> ROW_MAPPER = (rs, rowNum) -> new ChecklistParameterRecord(
            MasterDataQuerySupport.readUuid(rs, "id"),
            MasterDataQuerySupport.readUuid(rs, "checklist_id"),
            MasterDataQuerySupport.readUuid(rs, "parameter_id"),
            rs.getString("code"),
            rs.getString("name"),
            ParameterKind.valueOf(rs.getString("kind")),
            ParameterDataType.valueOf(rs.getString("data_type")),
            rs.getString("unit"),
            rs.getInt("position"),
            rs.getBoolean("active"));

    private final JdbcTemplate jdbcTemplate;

    public JdbcChecklistParameterRepository(ObjectProvider<JdbcTemplate> jdbcTemplateProvider) {
        this.jdbcTemplate = jdbcTemplateProvider.getIfAvailable();
    }

    @Override
    public List<ChecklistParameterRecord> findByChecklistId(UUID checklistId) {
        if (jdbcTemplate == null || checklistId == null) {
            return List.of();
        }
        return jdbcTemplate.query(
                SELECT_JOIN + " WHERE cp.checklist_id = ? ORDER BY cp.position ASC, cp.id ASC",
                ROW_MAPPER,
                checklistId);
    }

    @Override
    public Optional<ChecklistParameterRecord> findByChecklistIdAndParameterId(UUID checklistId, UUID parameterId) {
        if (jdbcTemplate == null || checklistId == null || parameterId == null) {
            return Optional.empty();
        }
        List<ChecklistParameterRecord> rows = jdbcTemplate.query(
                SELECT_JOIN + " WHERE cp.checklist_id = ? AND cp.parameter_id = ?",
                ROW_MAPPER,
                checklistId, parameterId);
        return rows.stream().findFirst();
    }

    @Override
    public boolean existsByChecklistIdAndParameterId(UUID checklistId, UUID parameterId) {
        if (jdbcTemplate == null || checklistId == null || parameterId == null) {
            return false;
        }
        Boolean exists = jdbcTemplate.queryForObject(
                "SELECT EXISTS (SELECT 1 FROM checklist_parameters WHERE checklist_id = ? AND parameter_id = ?)",
                Boolean.class,
                checklistId, parameterId);
        return Boolean.TRUE.equals(exists);
    }

    @Override
    public boolean isParameterAlreadyEffectiveOnAnyOperationUsingChecklist(UUID checklistId, UUID parameterId) {
        if (jdbcTemplate == null || checklistId == null || parameterId == null) {
            return false;
        }
        Boolean exists = jdbcTemplate.queryForObject(
                "SELECT EXISTS ("
                        + "SELECT 1 FROM operation_checklists oc "
                        + "WHERE oc.checklist_id = ? "
                        + "AND ("
                        + "  EXISTS (SELECT 1 FROM operation_parameters op WHERE op.operation_id = oc.operation_id AND op.parameter_id = ?) "
                        + "  OR EXISTS (SELECT 1 FROM operation_checklists oc2 "
                        + "             JOIN checklist_parameters cp2 ON cp2.checklist_id = oc2.checklist_id "
                        + "             WHERE oc2.operation_id = oc.operation_id AND oc2.checklist_id <> ? AND cp2.parameter_id = ?)"
                        + "))",
                Boolean.class,
                checklistId, parameterId, checklistId, parameterId);
        return Boolean.TRUE.equals(exists);
    }

    @Override
    public int maxPosition(UUID checklistId) {
        if (jdbcTemplate == null || checklistId == null) {
            return 0;
        }
        Integer max = jdbcTemplate.queryForObject(
                "SELECT COALESCE(MAX(position), 0) FROM checklist_parameters WHERE checklist_id = ?",
                Integer.class,
                checklistId);
        return max == null ? 0 : max;
    }

    @Override
    public ChecklistParameterRecord insert(UUID id, UUID checklistId, UUID parameterId, int position) {
        jdbcTemplate.update(
                "INSERT INTO checklist_parameters (id, checklist_id, parameter_id, position) VALUES (?, ?, ?, ?)",
                id, checklistId, parameterId, position);
        return findByChecklistIdAndParameterId(checklistId, parameterId).orElseThrow();
    }

    @Override
    public void deleteAndCompact(UUID checklistId, UUID parameterId) {
        jdbcTemplate.update(
                "DELETE FROM checklist_parameters WHERE checklist_id = ? AND parameter_id = ?",
                checklistId, parameterId);
        List<UUID> remainingParamIds = jdbcTemplate.queryForList(
                "SELECT parameter_id FROM checklist_parameters WHERE checklist_id = ? ORDER BY position ASC, id ASC",
                UUID.class,
                checklistId);
        if (!remainingParamIds.isEmpty()) {
            reorder(checklistId, remainingParamIds);
        }
    }

    @Override
    public void reorder(UUID checklistId, List<UUID> orderedParameterIds) {
        jdbcTemplate.update(
                "UPDATE checklist_parameters SET position = position + 1000000 WHERE checklist_id = ?",
                checklistId);
        for (int i = 0; i < orderedParameterIds.size(); i++) {
            jdbcTemplate.update(
                    "UPDATE checklist_parameters SET position = ? WHERE checklist_id = ? AND parameter_id = ?",
                    i + 1, checklistId, orderedParameterIds.get(i));
        }
    }
}
