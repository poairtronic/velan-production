package com.velan.production.report;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Date;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

@Service
public class ReportDeliveryService {

    private static final Logger log = LoggerFactory.getLogger(ReportDeliveryService.class);
    private static final ZoneId IST = ZoneId.of("Asia/Kolkata");

    private final NamedParameterJdbcTemplate jdbc;
    private final ReportCatalogService catalogService;
    private final boolean realDeliveryEnabled;
    private final Path devCaptureDir;
    private final Map<UUID, Instant> lastSendNowByUser = new ConcurrentHashMap<>();

    public ReportDeliveryService(
            NamedParameterJdbcTemplate jdbc,
            ReportCatalogService catalogService,
            @Value("${app.mail.real-delivery-enabled:false}") boolean realDeliveryEnabled,
            @Value("${app.mail.dev-capture-dir:backend/dev-mail-out}") String devCaptureDir) {
        this.jdbc = jdbc;
        this.catalogService = catalogService;
        this.realDeliveryEnabled = realDeliveryEnabled;
        this.devCaptureDir = Path.of(devCaptureDir);
    }

    @Transactional
    public DeliveryResult sendUserReportsNow(UUID userId, Set<String> permissions, boolean isAdmin) throws IOException {
        Instant now = Instant.now();
        Instant last = lastSendNowByUser.get(userId);
        if (last != null && now.isBefore(last.plusSeconds(60))) {
            long waitSec = 60 - (now.getEpochSecond() - last.getEpochSecond());
            throw new ResponseStatusException(HttpStatus.TOO_MANY_REQUESTS,
                    "Please wait " + Math.max(1, waitSec) + "s before sending reports again.");
        }

        List<ReportCatalogService.UserReportPreferenceItem> prefs = catalogService.listPreferencesForUser(userId, permissions, isAdmin)
                .stream().filter(p -> p.enabled()).toList();
        if (prefs.isEmpty()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "No reports enabled in My Reports.");
        }

        String keys = String.join(",", prefs.stream().map(p -> p.reportKey()).toList());
        LocalDate todayIst = LocalDate.now(IST);
        String status = realDeliveryEnabled ? "SENT" : "CAPTURED";

        if (!realDeliveryEnabled) {
            Files.createDirectories(devCaptureDir);
            String html = "<html><body><h2>Velan Reports (" + todayIst + ")</h2><p>Reports: " + keys + "</p></body></html>";
            Files.writeString(devCaptureDir.resolve("report-" + userId + "-" + todayIst + ".html"), html, StandardCharsets.UTF_8);
            for (var p : prefs) {
                byte[] xlsx = ReportCatalogWorkbookBuilder.buildWorkbook(
                        p.reportKey(), ReportCatalogWorkbookBuilder.headersFor(p.reportKey()), List.of());
                Files.write(devCaptureDir.resolve(p.reportKey().toLowerCase() + "-" + todayIst + ".xlsx"), xlsx);
            }
            log.info("Captured dev report email for user {} ({}) to {}", userId, keys, devCaptureDir);
        }

        jdbc.update("""
                INSERT INTO report_delivery_log (id, user_id, report_date, report_keys, source, status, attempts, sent_at, created_at)
                VALUES (:id, :userId, :reportDate, :keys, 'SEND_NOW', :status, 1, NOW(), NOW())
                """, new MapSqlParameterSource()
                .addValue("id", UUID.randomUUID())
                .addValue("userId", userId)
                .addValue("reportDate", Date.valueOf(todayIst))
                .addValue("keys", keys)
                .addValue("status", status));

        lastSendNowByUser.put(userId, now);
        return new DeliveryResult(status, keys, now);
    }

    @Transactional(readOnly = true)
    public List<DeliveryLogRow> listDeliveries(UUID userId, boolean isAdmin) {
        String sql = isAdmin
                ? "SELECT id, user_id, report_date, report_keys, status, attempts, last_error, sent_at FROM report_delivery_log ORDER BY created_at DESC LIMIT 50"
                : "SELECT id, user_id, report_date, report_keys, status, attempts, last_error, sent_at FROM report_delivery_log WHERE user_id = :userId ORDER BY created_at DESC LIMIT 50";
        return jdbc.query(sql, new MapSqlParameterSource("userId", userId), (rs, i) -> new DeliveryLogRow(
                rs.getObject("id", UUID.class),
                rs.getObject("user_id", UUID.class),
                rs.getDate("report_date").toLocalDate(),
                rs.getString("report_keys"),
                rs.getString("status"),
                rs.getInt("attempts"),
                rs.getString("last_error"),
                rs.getTimestamp("sent_at") != null ? rs.getTimestamp("sent_at").toInstant() : null
        ));
    }

    public record DeliveryResult(String status, String reportKeys, Instant sentAt) {}
    public record DeliveryLogRow(UUID id, UUID userId, LocalDate reportDate, String reportKeys, String status, int attempts, String lastError, Instant sentAt) {}
}
