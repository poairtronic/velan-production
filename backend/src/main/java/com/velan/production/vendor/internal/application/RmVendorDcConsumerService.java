package com.velan.production.vendor.internal.application;

import com.velan.production.integration.api.RmVendorDcInboxPort;
import com.velan.production.integration.api.RmVendorDcInboxPort.CutoverState;
import com.velan.production.integration.api.RmVendorDcInboxPort.PendingVendorDcEvent;
import com.velan.production.integration.api.VendorReturnNotice;
import com.velan.production.shared.audit.AuditAction;
import com.velan.production.shared.audit.AuditEvent;
import com.velan.production.shared.audit.AuditService;
import com.velan.production.shared.error.BusinessRuleException;
import com.velan.production.shared.error.NotFoundException;
import com.velan.production.vendor.api.RmVendorDcConsumerPort;
import com.velan.production.vendor.api.VendorDcAttentionRaisedEvent;
import com.velan.production.vendor.api.domain.RmDcAttentionCode;
import com.velan.production.vendor.api.domain.VendorDcStatus;
import com.velan.production.vendor.internal.domain.RmDcLine;
import com.velan.production.vendor.internal.domain.RmDcLineKey;
import com.velan.production.vendor.internal.domain.RmDcLineResolver;
import com.velan.production.vendor.internal.domain.RmDcLineResolver.ResolutionContext;
import com.velan.production.vendor.internal.domain.RmDcLineResolver.RevisionEvaluation;
import com.velan.production.vendor.internal.domain.RmDcResolution;
import com.velan.production.vendor.internal.domain.RmVendorDcConsumerRepository;
import com.velan.production.vendor.internal.domain.RmVendorDcConsumerRepository.AttentionItemPayload;
import com.velan.production.vendor.internal.domain.RmVendorDcConsumerRepository.AutoCreatedVendor;
import com.velan.production.vendor.internal.domain.RmVendorDcConsumerRepository.DcAttentionInsert;
import com.velan.production.vendor.internal.domain.RmVendorDcConsumerRepository.ExistingRmTrackerGroup;
import com.velan.production.vendor.internal.domain.RmVendorDcConsumerRepository.RmTrackerInsert;
import com.velan.production.vendor.internal.domain.RmVendorDcConsumerRepository.RmTrackerRevisionUpdate;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;

/**
 * Phase 35.4 consumer engine: translates {@code VENDOR_DC} inbox events into
 * {@code vendor_dc_trackers} ({@code source='RM'}) or {@code rm_intake_attention} items.
 */
@Service
public class RmVendorDcConsumerService implements RmVendorDcConsumerPort {

    private static final int DEFAULT_MAX_RETRIES = 3;
    private static final ObjectMapper JSON = JsonMapper.builder().build();

    private final RmVendorDcInboxPort inboxPort;
    @Autowired(required = false)
    private VendorMarkDcLinkService vendorMarkDcLinkService;

    private final RmVendorDcConsumerRepository repository;
    private final RmDcLineResolver resolver;
    private final AuditService auditService;
    private final TransactionTemplate transactionTemplate;
    private final Clock clock;
    private final ApplicationEventPublisher eventPublisher;

    @Autowired
    public RmVendorDcConsumerService(
            RmVendorDcInboxPort inboxPort,
            RmVendorDcConsumerRepository repository,
            AuditService auditService,
            ObjectProvider<TransactionTemplate> transactionTemplateProvider,
            ObjectProvider<Clock> clockProvider,
            ObjectProvider<ApplicationEventPublisher> eventPublisherProvider) {
        this(
                inboxPort,
                repository,
                new RmDcLineResolver(),
                auditService,
                transactionTemplateProvider != null ? transactionTemplateProvider.getIfAvailable() : null,
                clockProvider != null ? clockProvider.getIfAvailable(Clock::systemUTC) : Clock.systemUTC(),
                eventPublisherProvider != null ? eventPublisherProvider.getIfAvailable() : null);
    }

    public RmVendorDcConsumerService(
            RmVendorDcInboxPort inboxPort,
            RmVendorDcConsumerRepository repository,
            RmDcLineResolver resolver,
            AuditService auditService,
            TransactionTemplate transactionTemplate,
            Clock clock) {
        this(inboxPort, repository, resolver, auditService, transactionTemplate, clock, null);
    }

    public RmVendorDcConsumerService(
            RmVendorDcInboxPort inboxPort,
            RmVendorDcConsumerRepository repository,
            RmDcLineResolver resolver,
            AuditService auditService,
            TransactionTemplate transactionTemplate,
            Clock clock,
            ApplicationEventPublisher eventPublisher) {
        this.inboxPort = Objects.requireNonNull(inboxPort, "inboxPort must not be null");
        this.repository = Objects.requireNonNull(repository, "repository must not be null");
        this.resolver = Objects.requireNonNull(resolver, "resolver must not be null");
        this.auditService = auditService;
        this.transactionTemplate = transactionTemplate;
        this.clock = clock == null ? Clock.systemUTC() : clock;
        this.eventPublisher = eventPublisher;
    }

    @Override
    public ConsumeBatchReport consumePendingBatch(int maxEvents) {
        if (!inboxPort.isVendorDcLive()) {
            return new ConsumeBatchReport(0, 0, 0, 0, 0);
        }

        Instant now = clock.instant();
        CutoverState cutover = inboxPort.getOrInitVendorDcCutoverAt(now);
        if (cutover.initializedNow()) {
            recordAudit(AuditAction.CREATE, "RM_VENDOR_DC_CUTOVER", null,
                    "Initialized VENDOR_DC cutover timestamp at " + cutover.cutoverAt());
        }

        int batchLimit = maxEvents > 0 ? maxEvents : 50;
        List<PendingVendorDcEvent> events = inboxPort.loadPendingVendorDcEvents(batchLimit);
        if (events.isEmpty()) {
            return new ConsumeBatchReport(0, 0, 0, 0, 0);
        }

        List<ParsedEvent> parsed = new ArrayList<>();
        int failed = 0;
        for (PendingVendorDcEvent event : events) {
            Optional<VendorReturnNotice> noticeOpt = inboxPort.parseVendorReturnNotice(event.normalizedPayloadJson());
            if (noticeOpt.isEmpty()) {
                inboxPort.markFailedOrRetry(
                        event.id(), event.retryCount(), "Invalid VENDOR_DC payload", DEFAULT_MAX_RETRIES, now);
                failed++;
                continue;
            }
            try {
                RmDcLine line = RmDcLine.from(noticeOpt.get(), event.payloadHash());
                parsed.add(new ParsedEvent(event, line));
            } catch (Exception ex) {
                inboxPort.markFailedOrRetry(
                        event.id(), event.retryCount(), ex.getMessage(), DEFAULT_MAX_RETRIES, now);
                failed++;
            }
        }

        if (parsed.isEmpty()) {
            return new ConsumeBatchReport(events.size(), 0, 0, 0, failed);
        }

        List<RmDcLineKey> lineKeys = parsed.stream().map(p -> p.line().key()).distinct().toList();
        List<String> rmScIds = parsed.stream().map(p -> p.line().rmScId()).filter(Objects::nonNull).distinct().toList();
        List<String> scNumbers = parsed.stream().map(p -> p.line().sizeCardNo()).filter(Objects::nonNull).distinct().toList();

        BatchCounts counts = runInTransaction(() -> {
            Map<RmDcLineKey, ExistingRmTrackerGroup> existingByKey = repository.loadExistingRmTrackers(lineKeys);
            ResolutionContext context = repository.loadBatchResolutionContext(rmScIds, scNumbers);

            List<RmTrackerInsert> trackerInserts = new ArrayList<>();
            List<RmTrackerRevisionUpdate> revisionUpdates = new ArrayList<>();
            List<DcAttentionInsert> attentionInserts = new ArrayList<>();
            List<String> autoResolveFingerprints = new ArrayList<>();
            List<UUID> consumedEventIds = new ArrayList<>();
            Map<String, UUID> vendorCache = new HashMap<>();

            int consumed = 0;
            int attentionRaised = 0;
            int ignored = 0;

            for (ParsedEvent item : parsed) {
                PendingVendorDcEvent event = item.event();
                RmDcLine line = item.line();
                ExistingRmTrackerGroup existing = existingByKey.get(line.key());

                if (existing != null) {
                    if (Objects.equals(existing.payloadHash(), line.payloadHash())) {
                        consumedEventIds.add(event.id());
                        ignored++;
                        continue;
                    }
                    RevisionEvaluation rev = resolver.evaluateRevision(existing.aggregateState(), line);
                    if (rev.applyUpdate()) {
                        revisionUpdates.add(new RmTrackerRevisionUpdate(
                                line.key(),
                                existing.splitSet(),
                                rev.nextQuantitySent(),
                                rev.nextRmReceivedQty(),
                                rev.nextRmReturnStatus(),
                                line.dispatchedQuantity(),
                                line.batchNo(),
                                line.processName(),
                                line.rmCreatedAt(),
                                line.payloadHash(),
                                now));
                        autoResolveFingerprints.add(fingerprintFor(line.key()));
                        consumed++;
                    } else {
                        for (RmDcAttentionCode code : rev.flags()) {
                            attentionInserts.add(buildAttention(
                                    code, "WARN", null, line, rev.detail(), now));
                        }
                        attentionRaised += rev.flags().size();
                    }
                    consumedEventIds.add(event.id());
                    continue;
                }

                Instant effectiveCreatedAt = line.rmCreatedAt() != null ? line.rmCreatedAt() : event.firstSeenAt();
                if (effectiveCreatedAt != null && effectiveCreatedAt.isBefore(cutover.cutoverAt())) {
                    attentionInserts.add(buildAttention(
                            RmDcAttentionCode.RM_DC_PRE_CUTOVER,
                            "WARN",
                            null,
                            line,
                            "Pre-cutover RM DC " + line.dcNumber() + " awaiting PM import or dismissal",
                            now));
                    attentionRaised++;
                    consumedEventIds.add(event.id());
                    continue;
                }

                RmDcResolution resolution = resolver.resolve(line, context);
                if (resolution.resolved()) {
                    UUID vendorId = resolveOrAutoCreateVendorId(line, resolution, vendorCache, now);
                    trackerInserts.add(new RmTrackerInsert(
                            UUID.randomUUID(),
                            resolution.scId(),
                            resolution.scProductId(),
                            resolution.snapshotStepId(),
                            vendorId,
                            line.dcNumber(),
                            line.dispatchedQuantity(),
                            VendorDcStatus.NOT_RECEIVED,
                            line.key().rmDcId(),
                            line.key().rmDcLineKey(),
                            line.receivedQuantity(),
                            line.returnStatus(),
                            line.dispatchedQuantity(),
                            line.batchNo(),
                            line.processName(),
                            line.rmCreatedAt(),
                            line.payloadHash(),
                            now));
                    autoResolveFingerprints.add(fingerprintFor(line.key()));
                    consumed++;
                } else {
                    for (RmDcAttentionCode code : resolution.reasonCodes()) {
                        attentionInserts.add(buildAttention(
                                code,
                                code == RmDcAttentionCode.RM_DC_SC_CANCELLED ? "INFO" : "WARN",
                                null,
                                line,
                                resolution.detail(),
                                now));
                    }
                    attentionRaised += resolution.reasonCodes().size();
                }
                consumedEventIds.add(event.id());
            }

            repository.insertRmTrackersBatch(trackerInserts);
            if (vendorMarkDcLinkService != null) {
                for (RmTrackerInsert t : trackerInserts) {
                    vendorMarkDcLinkService.linkDcToMarks(
                            t.id(), t.scProductId(), t.snapshotStepId(), t.vendorId(), t.quantitySent());
                }
            }
            repository.applyRevisionUpdatesBatch(revisionUpdates);
            repository.insertAttentionsBatch(attentionInserts);
            if (eventPublisher != null && !attentionInserts.isEmpty()) {
                Map<UUID, List<DcAttentionInsert>> bySc = new LinkedHashMap<>();
                for (DcAttentionInsert ins : attentionInserts) {
                    bySc.computeIfAbsent(ins.scId(), k -> new ArrayList<>()).add(ins);
                }
                bySc.forEach((scId, list) -> eventPublisher.publishEvent(
                        new VendorDcAttentionRaisedEvent(scId, list.get(0).id(), list.size())));
            }
            repository.autoResolveOpenAttentionsByFingerprints(
                    autoResolveFingerprints, "auto-resolved: RM VENDOR_DC line resolved", now);
            inboxPort.markConsumedBatch(consumedEventIds, now);

            return new BatchCounts(consumed, attentionRaised, ignored);
        });

        return new ConsumeBatchReport(events.size(), counts.consumed(), counts.attentionRaised(), counts.ignored(), failed);
    }

    @Override
    public boolean reEvaluateAttentionItem(UUID attentionId, UUID actorId) {
        Objects.requireNonNull(attentionId, "attentionId must not be null");
        AttentionItemPayload item = repository.findAttentionById(attentionId)
                .orElseThrow(() -> new NotFoundException("Attention item not found: " + attentionId));

        if (!"OPEN".equals(item.status())) {
            throw new BusinessRuleException("Only OPEN attention items can be re-evaluated");
        }
        if (!RmDcAttentionCode.RM_DC_SC_UNKNOWN.name().equals(item.reasonCode())
                && !RmDcAttentionCode.RM_DC_PRODUCT_UNMATCHED.name().equals(item.reasonCode())) {
            throw new BusinessRuleException(
                    "Attention reason " + item.reasonCode() + " cannot be re-evaluated");
        }

        RmDcLine line = extractLineFromDetailJson(item.detailJson());
        Instant now = clock.instant();

        return runInTransaction(() -> {
            ResolutionContext ctx = repository.loadBatchResolutionContext(
                    line.rmScId() != null ? List.of(line.rmScId()) : List.of(),
                    List.of(line.sizeCardNo()));
            RmDcResolution resolution = resolver.resolve(line, ctx);
            if (!resolution.resolved()) {
                return false;
            }
            UUID vendorId = resolveOrAutoCreateVendorId(line, resolution, new HashMap<>(), now);
            repository.insertRmTrackersBatch(List.of(new RmTrackerInsert(
                    UUID.randomUUID(),
                    resolution.scId(),
                    resolution.scProductId(),
                    resolution.snapshotStepId(),
                    vendorId,
                    line.dcNumber(),
                    line.dispatchedQuantity(),
                    VendorDcStatus.NOT_RECEIVED,
                    line.key().rmDcId(),
                    line.key().rmDcLineKey(),
                    line.receivedQuantity(),
                    line.returnStatus(),
                    line.dispatchedQuantity(),
                    line.batchNo(),
                    line.processName(),
                    line.rmCreatedAt(),
                    line.payloadHash(),
                    now)));
            repository.markAttentionResolved(attentionId, actorId, "Re-evaluated and imported", now);
            return true;
        });
    }

    private UUID resolveOrAutoCreateVendorId(
            RmDcLine line,
            RmDcResolution resolution,
            Map<String, UUID> vendorCache,
            Instant now) {
        if (!resolution.vendorAutoCreateNeeded() && resolution.vendorId() != null) {
            return resolution.vendorId();
        }
        String cacheKey = (line.vendorCode() != null ? line.vendorCode() : line.vendorName()).trim().toLowerCase();
        UUID cached = vendorCache.get(cacheKey);
        if (cached != null) {
            return cached;
        }
        AutoCreatedVendor created = repository.getOrCreateVendor(line.vendorCode(), line.vendorName(), now);
        if (created.createdNow()) {
            recordAudit(AuditAction.CREATE, "VENDOR", created.vendorId(),
                    "Auto-created vendor from RM VENDOR_DC: code=" + created.code() + ", name=" + created.name());
        }
        vendorCache.put(cacheKey, created.vendorId());
        return created.vendorId();
    }

    private DcAttentionInsert buildAttention(
            RmDcAttentionCode code,
            String severity,
            UUID scId,
            RmDcLine line,
            String detail,
            Instant now) {
        return new DcAttentionInsert(
                UUID.randomUUID(),
                code,
                severity,
                line.rmScId(),
                scId,
                line.key().rmDcLineKey(),
                line.sizeCardNo(),
                serializeDetailJson(line, detail),
                fingerprintFor(line.key()),
                now);
    }

    static String fingerprintFor(RmDcLineKey key) {
        String raw = "VENDOR_DC|" + key.rmDcId() + "|" + key.rmDcLineKey();
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(raw.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest);
        } catch (Exception ex) {
            return Integer.toHexString(raw.hashCode());
        }
    }

    private String serializeDetailJson(RmDcLine line, String detail) {
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("rmDcId", line.key().rmDcId());
        payload.put("rmDcLineKey", line.key().rmDcLineKey());
        payload.put("dcNumber", line.dcNumber());
        payload.put("rmScId", line.rmScId());
        payload.put("sizeCardNo", line.sizeCardNo());
        payload.put("productName", line.productName());
        payload.put("vendorCode", line.vendorCode());
        payload.put("vendorName", line.vendorName());
        payload.put("processName", line.processName());
        payload.put("batchNo", line.batchNo());
        payload.put("dispatchedQuantity", line.dispatchedQuantity());
        payload.put("receivedQuantity", line.receivedQuantity());
        payload.put("returnStatus", line.returnStatus().name());
        payload.put("rmCreatedAt", line.rmCreatedAt() != null ? line.rmCreatedAt().toString() : null);
        payload.put("payloadHash", line.payloadHash());
        payload.put("detail", detail);
        payload.put("summary", "SC " + line.sizeCardNo() + " " + line.productName()
                + " returned via DC " + line.dcNumber() + " from vendor " + line.vendorName());
        return JSON.writeValueAsString(payload);
    }

    private RmDcLine extractLineFromDetailJson(String detailJson) {
        if (detailJson == null || detailJson.isBlank()) {
            throw new BusinessRuleException("Attention item has no DC line context");
        }
        JsonNode node = JSON.readTree(detailJson);
        VendorReturnNotice notice = new VendorReturnNotice(
                textOrNull(node, "rmDcId"),
                textOrNull(node, "dcNumber"),
                textOrNull(node, "rmScId"),
                textOrNull(node, "sizeCardNo"),
                textOrNull(node, "rmDcLineKey"),
                textOrNull(node, "productName"),
                textOrNull(node, "vendorCode"),
                textOrNull(node, "vendorName"),
                textOrNull(node, "processName"),
                textOrNull(node, "batchNo"),
                node.path("dispatchedQuantity").asInt(),
                node.path("receivedQuantity").asInt(),
                VendorDcStatus.valueOf(node.path("returnStatus").asString()),
                node.hasNonNull("rmCreatedAt") ? Instant.parse(node.get("rmCreatedAt").asString()) : null);
        return RmDcLine.from(notice, textOrNull(node, "payloadHash"));
    }

    private static String textOrNull(JsonNode node, String field) {
        JsonNode child = node.get(field);
        return child == null || child.isNull() ? null : child.asString();
    }

    private void recordAudit(AuditAction action, String entityType, UUID entityId, String reason) {
        if (auditService == null) {
            return;
        }
        auditService.record(new AuditEvent(
                action,
                "vendor",
                entityType,
                entityId,
                null,
                null,
                reason));
    }

    private <T> T runInTransaction(java.util.function.Supplier<T> action) {
        if (transactionTemplate == null) {
            return action.get();
        }
        return transactionTemplate.execute(status -> action.get());
    }

    private record ParsedEvent(PendingVendorDcEvent event, RmDcLine line) {
    }

    private record BatchCounts(int consumed, int attentionRaised, int ignored) {
    }
}
