package com.velan.production.execution.internal.persistence;

import com.velan.production.execution.internal.application.ProductSetCompletionRepository;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

@Repository
public class JdbcProductSetCompletionRepository implements ProductSetCompletionRepository {

    private final JdbcTemplate jdbcTemplate;

    @Autowired
    public JdbcProductSetCompletionRepository(ObjectProvider<JdbcTemplate> jdbcTemplateProvider) {
        this(jdbcTemplateProvider != null ? jdbcTemplateProvider.getIfAvailable() : null);
    }

    public JdbcProductSetCompletionRepository(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
    }

    @Override
    public Optional<Integer> findScProductOrderedQty(UUID scId, UUID scProductId) {
        var rows = jdbcTemplate.query(
                "SELECT quantity FROM sc_products WHERE id = ? AND sc_id = ?",
                (rs, rowNum) -> rs.getInt("quantity"),
                scProductId,
                scId
        );
        return rows.stream().findFirst();
    }

    @Override
    public UUID insertSetDefinition(
            UUID scId, String setCode, String setName, int orderedSetQty, boolean independentProduct) {
        UUID id = UUID.randomUUID();
        jdbcTemplate.update(
                """
                INSERT INTO sc_set_definitions (
                    id, sc_id, set_code, set_name, ordered_set_qty, completed_set_qty, is_independent_product
                ) VALUES (?, ?, ?, ?, ?, 0, ?)
                """,
                id,
                scId,
                setCode,
                setName,
                orderedSetQty,
                independentProduct
        );
        return id;
    }

    @Override
    public void insertSetComponent(UUID setDefinitionId, UUID scProductId, int qtyPerSet) {
        jdbcTemplate.update(
                """
                INSERT INTO sc_set_components (id, set_definition_id, sc_product_id, qty_per_set)
                VALUES (?, ?, ?, ?)
                """,
                UUID.randomUUID(),
                setDefinitionId,
                scProductId,
                qtyPerSet
        );
    }

    @Override
    public List<SetDefinitionRow> findAndLockSetsByScId(UUID scId) {
        return jdbcTemplate.query(
                """
                SELECT id, sc_id, set_code, set_name, ordered_set_qty, completed_set_qty, is_independent_product, version
                FROM sc_set_definitions
                WHERE sc_id = ?
                ORDER BY set_code
                FOR UPDATE
                """,
                (rs, rowNum) -> new SetDefinitionRow(
                        rs.getObject("id", UUID.class),
                        rs.getObject("sc_id", UUID.class),
                        rs.getString("set_code"),
                        rs.getString("set_name"),
                        rs.getInt("ordered_set_qty"),
                        rs.getInt("completed_set_qty"),
                        rs.getBoolean("is_independent_product"),
                        rs.getLong("version")
                ),
                scId
        );
    }

    @Override
    public List<SetComponentRow> findComponentsBySetId(UUID setDefinitionId) {
        return jdbcTemplate.query(
                """
                SELECT id, set_definition_id, sc_product_id, qty_per_set
                FROM sc_set_components
                WHERE set_definition_id = ?
                """,
                (rs, rowNum) -> new SetComponentRow(
                        rs.getObject("id", UUID.class),
                        rs.getObject("set_definition_id", UUID.class),
                        rs.getObject("sc_product_id", UUID.class),
                        rs.getInt("qty_per_set")
                ),
                setDefinitionId
        );
    }

    @Override
    public int countEligibleCompletedPieces(UUID scProductId) {
        Integer count = jdbcTemplate.queryForObject(
                """
                SELECT COUNT(*)
                FROM pieces
                WHERE sc_product_id = ?
                  AND status = 'COMPLETED'
                """,
                Integer.class,
                scProductId
        );
        return count == null ? 0 : count;
    }

    @Override
    public boolean updateCompletedSetQty(UUID setDefinitionId, int completedSetQty, long expectedVersion) {
        int updated = jdbcTemplate.update(
                """
                UPDATE sc_set_definitions
                SET completed_set_qty = ?,
                    version = version + 1,
                    updated_at = NOW()
                WHERE id = ?
                  AND version = ?
                """,
                completedSetQty,
                setDefinitionId,
                expectedVersion
        );
        return updated == 1;
    }
}
