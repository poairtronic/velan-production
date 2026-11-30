package com.velan.production.engineering.internal.infrastructure;

import com.velan.production.engineering.internal.domain.ParameterOptionRecord;
import com.velan.production.engineering.internal.domain.ParameterOptionRepository;
import com.velan.production.shared.persistence.MasterDataQuerySupport;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Repository;

@Repository
public class JdbcParameterOptionRepository implements ParameterOptionRepository {

    private static final RowMapper<ParameterOptionRecord> ROW_MAPPER = (rs, rowNum) -> new ParameterOptionRecord(
            MasterDataQuerySupport.readUuid(rs, "id"),
            MasterDataQuerySupport.readUuid(rs, "parameter_id"),
            rs.getString("code"),
            rs.getString("label"),
            rs.getInt("position"),
            rs.getBoolean("active"));

    private final JdbcTemplate jdbcTemplate;

    public JdbcParameterOptionRepository(ObjectProvider<JdbcTemplate> jdbcTemplateProvider) {
        this.jdbcTemplate = jdbcTemplateProvider.getIfAvailable();
    }

    @Override
    public List<ParameterOptionRecord> findByParameterId(UUID parameterId) {
        if (jdbcTemplate == null || parameterId == null) {
            return List.of();
        }
        return jdbcTemplate.query(
                "SELECT id, parameter_id, code, label, position, active "
                        + "FROM parameter_options WHERE parameter_id = ? ORDER BY position ASC, id ASC",
                ROW_MAPPER,
                parameterId);
    }

    @Override
    public Optional<ParameterOptionRecord> findByIdAndParameterId(UUID optionId, UUID parameterId) {
        if (jdbcTemplate == null || optionId == null || parameterId == null) {
            return Optional.empty();
        }
        List<ParameterOptionRecord> rows = jdbcTemplate.query(
                "SELECT id, parameter_id, code, label, position, active "
                        + "FROM parameter_options WHERE id = ? AND parameter_id = ?",
                ROW_MAPPER,
                optionId, parameterId);
        return rows.stream().findFirst();
    }

    @Override
    public boolean existsByParameterIdAndCodeIgnoreCase(UUID parameterId, String code) {
        if (jdbcTemplate == null || parameterId == null) {
            return false;
        }
        Boolean exists = jdbcTemplate.queryForObject(
                "SELECT EXISTS (SELECT 1 FROM parameter_options WHERE parameter_id = ? AND LOWER(code) = LOWER(?))",
                Boolean.class,
                parameterId, code);
        return Boolean.TRUE.equals(exists);
    }

    @Override
    public int maxPosition(UUID parameterId) {
        if (jdbcTemplate == null || parameterId == null) {
            return 0;
        }
        Integer max = jdbcTemplate.queryForObject(
                "SELECT COALESCE(MAX(position), 0) FROM parameter_options WHERE parameter_id = ?",
                Integer.class,
                parameterId);
        return max == null ? 0 : max;
    }

    @Override
    public ParameterOptionRecord insert(UUID id, UUID parameterId, String code, String label, int position) {
        jdbcTemplate.update(
                "INSERT INTO parameter_options (id, parameter_id, code, label, position, active) "
                        + "VALUES (?, ?, ?, ?, ?, TRUE)",
                id, parameterId, code, label, position);
        return new ParameterOptionRecord(id, parameterId, code, label, position, true);
    }

    @Override
    public ParameterOptionRecord updateLabel(UUID optionId, UUID parameterId, String label) {
        jdbcTemplate.update(
                "UPDATE parameter_options SET label = ? WHERE id = ? AND parameter_id = ?",
                label, optionId, parameterId);
        return findByIdAndParameterId(optionId, parameterId).orElseThrow();
    }

    @Override
    public ParameterOptionRecord updateActive(UUID optionId, UUID parameterId, boolean active) {
        jdbcTemplate.update(
                "UPDATE parameter_options SET active = ? WHERE id = ? AND parameter_id = ?",
                active, optionId, parameterId);
        return findByIdAndParameterId(optionId, parameterId).orElseThrow();
    }

    @Override
    public void deactivateAllByParameterId(UUID parameterId) {
        if (jdbcTemplate == null || parameterId == null) {
            return;
        }
        jdbcTemplate.update(
                "UPDATE parameter_options SET active = FALSE WHERE parameter_id = ? AND active = TRUE",
                parameterId);
    }

    @Override
    public void reorder(UUID parameterId, List<UUID> orderedOptionIds) {
        // Offset by +1_000_000 first to satisfy position >= 1 and avoid uq_parameter_options_param_pos collisions
        jdbcTemplate.update(
                "UPDATE parameter_options SET position = position + 1000000 WHERE parameter_id = ?",
                parameterId);
        for (int i = 0; i < orderedOptionIds.size(); i++) {
            jdbcTemplate.update(
                    "UPDATE parameter_options SET position = ? WHERE id = ? AND parameter_id = ?",
                    i + 1, orderedOptionIds.get(i), parameterId);
        }
    }
}
