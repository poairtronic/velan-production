package com.velan.production.engineering.internal.infrastructure;

import com.velan.production.engineering.api.DrawingResponse;
import com.velan.production.engineering.internal.domain.DrawingRepository;
import java.sql.Array;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import tools.jackson.databind.ObjectMapper;

@Repository
public class JdbcDrawingRepository implements DrawingRepository {

    private final JdbcTemplate jdbcTemplate;
    private final ObjectMapper objectMapper;

    public JdbcDrawingRepository(ObjectProvider<JdbcTemplate> jdbcTemplateProvider, ObjectMapper objectMapper) {
        this.jdbcTemplate = jdbcTemplateProvider.getIfAvailable();
        this.objectMapper = objectMapper;
    }

    @Override
    public Optional<ScProductRow> lockScProductForUpdate(UUID scId, UUID scProductId) {
        return jdbcTemplate.query(
                "SELECT id, sc_id, product_id FROM sc_products WHERE id = ? AND sc_id = ? FOR UPDATE",
                (rs, rowNum) -> new ScProductRow(
                        rs.getObject("id", UUID.class),
                        rs.getObject("sc_id", UUID.class),
                        rs.getObject("product_id", UUID.class)),
                scProductId,
                scId).stream().findFirst();
    }

    @Override
    public Optional<SizeCardRow> lockSizeCardForUpdate(UUID scId) {
        return jdbcTemplate.query(
                "SELECT id, status FROM sc_headers WHERE id = ? FOR UPDATE",
                (rs, rowNum) -> new SizeCardRow(
                        rs.getObject("id", UUID.class),
                        rs.getString("status")),
                scId).stream().findFirst();
    }

    @Override
    public int countCurrentDrawings(UUID scId, UUID scProductId) {
        Integer count;
        if (scProductId != null) {
            count = jdbcTemplate.queryForObject(
                    "SELECT COUNT(*) FROM drawing_documents WHERE sc_id = ? AND sc_product_id = ? AND is_current = TRUE",
                    Integer.class,
                    scId,
                    scProductId);
        } else {
            count = jdbcTemplate.queryForObject(
                    "SELECT COUNT(*) FROM drawing_documents WHERE sc_id = ? AND sc_product_id IS NULL AND is_current = TRUE",
                    Integer.class,
                    scId);
        }
        return count != null ? count : 0;
    }

    @Override
    public void insertDrawing(
            UUID drawingId,
            UUID scId,
            UUID productId,
            UUID scProductId,
            String kind,
            UUID fileId,
            UUID createdBy,
            Instant createdAt,
            int versionNo) {
        jdbcTemplate.update("""
                INSERT INTO drawing_documents (
                    id, sc_id, product_id, sc_product_id, kind, file_id, created_by, created_at, is_current, version_no
                ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, TRUE, ?)
                """,
                drawingId,
                scId,
                productId,
                scProductId,
                kind,
                fileId,
                createdBy,
                Timestamp.from(createdAt),
                versionNo);
    }

    @Override
    public boolean sizeCardExists(UUID scId) {
        Boolean exists = jdbcTemplate.queryForObject(
                "SELECT EXISTS(SELECT 1 FROM sc_headers WHERE id = ?)",
                Boolean.class,
                scId);
        return Boolean.TRUE.equals(exists);
    }

    @Override
    public List<DrawingResponse> listDrawings(UUID scId, UUID scProductId, boolean includeSuperseded) {
        StringBuilder sql = new StringBuilder("""
                SELECT d.id AS drawing_id, d.kind, d.sc_product_id,
                       f.file_name, f.content_type, f.size_bytes,
                       d.version_no, d.is_current,
                       d.created_by AS uploaded_by, d.created_at AS uploaded_at, d.superseded_at
                FROM drawing_documents d
                JOIN files f ON f.id = d.file_id
                WHERE d.sc_id = ?
                """);
        List<Object> params = new ArrayList<>();
        params.add(scId);
        if (scProductId != null) {
            sql.append(" AND d.sc_product_id = ?");
            params.add(scProductId);
        }
        if (!includeSuperseded) {
            sql.append(" AND d.is_current = TRUE");
        }
        sql.append(" ORDER BY d.created_at ASC, d.version_no ASC");

        return jdbcTemplate.query(sql.toString(), (rs, rowNum) -> mapDrawingResponse(rs), params.toArray());
    }

    @Override
    public Optional<DrawingRow> findDrawingScope(UUID drawingId) {
        return jdbcTemplate.query("""
                SELECT id, sc_id, product_id, sc_product_id, kind, file_id, version_no, is_current
                FROM drawing_documents
                WHERE id = ?
                """,
                (rs, rowNum) -> mapDrawingRow(rs),
                drawingId).stream().findFirst();
    }

    @Override
    public Optional<DrawingRow> lockDrawingForUpdate(UUID drawingId) {
        return jdbcTemplate.query("""
                SELECT id, sc_id, product_id, sc_product_id, kind, file_id, version_no, is_current
                FROM drawing_documents
                WHERE id = ?
                FOR UPDATE
                """,
                (rs, rowNum) -> mapDrawingRow(rs),
                drawingId).stream().findFirst();
    }

    @Override
    public void markSuperseded(UUID oldDrawingId, Instant supersededAt, UUID supersededBy, UUID newDrawingId) {
        jdbcTemplate.update("""
                UPDATE drawing_documents
                SET is_current = FALSE,
                    superseded_at = ?,
                    superseded_by = ?,
                    superseded_by_drawing_id = ?
                WHERE id = ?
                """,
                Timestamp.from(supersededAt),
                supersededBy,
                newDrawingId,
                oldDrawingId);
    }

    @Override
    public List<ChainEntry> findVersionChain(UUID drawingId) {
        return jdbcTemplate.query("""
                WITH RECURSIVE
                ancestors AS (
                    SELECT d.id, d.file_id, d.superseded_by_drawing_id
                    FROM drawing_documents d
                    WHERE d.id = ?
                    UNION
                    SELECT prev.id, prev.file_id, prev.superseded_by_drawing_id
                    FROM drawing_documents prev
                    JOIN ancestors a ON prev.superseded_by_drawing_id = a.id
                ),
                descendants AS (
                    SELECT d.id, d.file_id, d.superseded_by_drawing_id
                    FROM drawing_documents d
                    WHERE d.id = ?
                    UNION
                    SELECT nxt.id, nxt.file_id, nxt.superseded_by_drawing_id
                    FROM drawing_documents nxt
                    JOIN descendants desc_node ON desc_node.superseded_by_drawing_id = nxt.id
                ),
                combined AS (
                    SELECT id, file_id FROM ancestors
                    UNION
                    SELECT id, file_id FROM descendants
                )
                SELECT c.id AS drawing_id, c.file_id, f.storage_key
                FROM combined c
                JOIN files f ON f.id = c.file_id
                """,
                (rs, rowNum) -> new ChainEntry(
                        rs.getObject("drawing_id", UUID.class),
                        rs.getObject("file_id", UUID.class),
                        rs.getString("storage_key")),
                drawingId,
                drawingId);
    }

    @Override
    public void deleteChainAndEnqueueOutbox(UUID scId, List<ChainEntry> chain) {
        if (chain.isEmpty()) {
            return;
        }
        UUID[] drawingIds = chain.stream().map(ChainEntry::drawingId).toArray(UUID[]::new);
        UUID[] fileIds = chain.stream().map(ChainEntry::fileId).distinct().toArray(UUID[]::new);

        jdbcTemplate.update(con -> {
            PreparedStatement ps = con.prepareStatement(
                    "UPDATE drawing_documents SET superseded_by_drawing_id = NULL WHERE id = ANY(?)");
            Array arr = con.createArrayOf("uuid", drawingIds);
            ps.setArray(1, arr);
            return ps;
        });

        jdbcTemplate.update(con -> {
            PreparedStatement ps = con.prepareStatement(
                    "DELETE FROM drawing_documents WHERE id = ANY(?)");
            Array arr = con.createArrayOf("uuid", drawingIds);
            ps.setArray(1, arr);
            return ps;
        });

        jdbcTemplate.update(con -> {
            PreparedStatement ps = con.prepareStatement(
                    "DELETE FROM files WHERE id = ANY(?)");
            Array arr = con.createArrayOf("uuid", fileIds);
            ps.setArray(1, arr);
            return ps;
        });

        jdbcTemplate.batchUpdate("""
                INSERT INTO outbox_events (id, aggregate_type, aggregate_id, event_type, payload, status, sc_id)
                VALUES (?, 'FILE', ?, 'STORAGE_DELETE', ?::jsonb, 'PENDING', ?)
                """,
                chain,
                chain.size(),
                (ps, entry) -> {
                    Map<String, Object> payload = new LinkedHashMap<>();
                    payload.put("file_id", entry.fileId().toString());
                    payload.put("storage_key", entry.storageKey());
                    ps.setObject(1, UUID.randomUUID());
                    ps.setString(2, entry.fileId().toString());
                    ps.setString(3, objectMapper.writeValueAsString(payload));
                    ps.setObject(4, scId);
                });
    }

    @Override
    public Optional<DrawingFileRow> findDrawingFile(UUID drawingId) {
        return jdbcTemplate.query("""
                SELECT d.id AS drawing_id, d.sc_id,
                       f.id AS file_id, f.storage_key, f.file_name, f.content_type, f.size_bytes
                FROM drawing_documents d
                JOIN files f ON f.id = d.file_id
                WHERE d.id = ?
                """,
                (rs, rowNum) -> new DrawingFileRow(
                        rs.getObject("drawing_id", UUID.class),
                        rs.getObject("sc_id", UUID.class),
                        rs.getObject("file_id", UUID.class),
                        rs.getString("storage_key"),
                        rs.getString("file_name"),
                        rs.getString("content_type"),
                        rs.getLong("size_bytes")),
                drawingId).stream().findFirst();
    }

    private static DrawingResponse mapDrawingResponse(ResultSet rs) throws SQLException {
        Timestamp supersededTs = rs.getTimestamp("superseded_at");
        return new DrawingResponse(
                rs.getObject("drawing_id", UUID.class),
                rs.getString("kind"),
                rs.getObject("sc_product_id", UUID.class),
                rs.getString("file_name"),
                rs.getString("content_type"),
                rs.getLong("size_bytes"),
                rs.getInt("version_no"),
                rs.getBoolean("is_current"),
                rs.getObject("uploaded_by", UUID.class),
                rs.getTimestamp("uploaded_at").toInstant(),
                supersededTs != null ? supersededTs.toInstant() : null);
    }

    private static DrawingRow mapDrawingRow(ResultSet rs) throws SQLException {
        return new DrawingRow(
                rs.getObject("id", UUID.class),
                rs.getObject("sc_id", UUID.class),
                rs.getObject("product_id", UUID.class),
                rs.getObject("sc_product_id", UUID.class),
                rs.getString("kind"),
                rs.getObject("file_id", UUID.class),
                rs.getInt("version_no"),
                rs.getBoolean("is_current"));
    }
}
