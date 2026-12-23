package com.velan.production.integration.internal.application;

import com.velan.production.integration.api.EcrReplacementIssueNotice;
import com.velan.production.integration.api.MaterialIssueNotice;
import com.velan.production.integration.api.SizeCardIntakeNotice;
import com.velan.production.integration.api.VendorReturnNotice;
import com.velan.production.integration.internal.domain.RmEntityType;
import com.velan.production.integration.internal.domain.RmInboxEvent;
import com.velan.production.integration.internal.domain.RmInboxRepository;
import com.velan.production.integration.internal.domain.RmMappedItem;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.MapperFeature;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.SerializationFeature;
import tools.jackson.databind.json.JsonMapper;

/**
 * Idempotent inbox upsert service using canonical sorted-key SHA-256 hashing and chunked batching.
 * Only writes to {@code rm_inbox_events}; never touches Phase 1–12 tables.
 */
@Service
public class RmInboxService {

    public static final int BATCH_CHUNK_SIZE = 500;
    static final String SUPERSEDED_REASON = "Superseded by newer payload";

    private final RmInboxRepository inboxRepository;
    private final ObjectMapper canonicalMapper;
    private final Clock clock;
    private final TransactionTemplate transactionTemplate;

    public RmInboxService(RmInboxRepository inboxRepository, ObjectProvider<Clock> clockProvider) {
        this(inboxRepository, clockProvider, null);
    }

    @org.springframework.beans.factory.annotation.Autowired
    public RmInboxService(
            RmInboxRepository inboxRepository,
            ObjectProvider<Clock> clockProvider,
            ObjectProvider<TransactionTemplate> txTemplateProvider) {
        this.inboxRepository = Objects.requireNonNull(inboxRepository, "inboxRepository must not be null");
        this.clock = clockProvider.getIfAvailable(Clock::systemUTC);
        this.transactionTemplate = txTemplateProvider != null ? txTemplateProvider.getIfAvailable() : null;
        this.canonicalMapper = JsonMapper.builder()
                .configure(MapperFeature.SORT_PROPERTIES_ALPHABETICALLY, true)
                .configure(SerializationFeature.ORDER_MAP_ENTRIES_BY_KEYS, true)
                .build();
    }

    @Transactional
    public boolean upsertSizeCard(RmMappedItem<SizeCardIntakeNotice> item) {
        return upsertSizeCardsBatch(List.of(item)) > 0;
    }

    @Transactional
    public boolean upsertMaterialIssue(RmMappedItem<MaterialIssueNotice> item) {
        return upsertMaterialIssuesBatch(List.of(item)) > 0;
    }

    @Transactional
    public boolean upsertVendorDc(RmMappedItem<VendorReturnNotice> item) {
        return upsertVendorDcsBatch(List.of(item)) > 0;
    }

    @Transactional
    public boolean upsertEcrIssue(RmMappedItem<EcrReplacementIssueNotice> item) {
        return upsertEcrIssuesBatch(List.of(item)) > 0;
    }

    public int upsertSizeCardsBatch(List<RmMappedItem<SizeCardIntakeNotice>> items) {
        return upsertBatch(RmEntityType.SC, items, item -> {
            SizeCardIntakeNotice dto = item.dto();
            String externalId = nonBlankOrFallback(dto.rmScId(), dto.sizeCardNo());
            return prepareCandidate(RmEntityType.SC, externalId, dto.sizeCardNo(), dto, item.rawPayload());
        });
    }

    public int upsertMaterialIssuesBatch(List<RmMappedItem<MaterialIssueNotice>> items) {
        return upsertBatch(RmEntityType.MATERIAL_ISSUE, items, item -> {
            MaterialIssueNotice dto = item.dto();
            String itemPart = nonBlankOrFallback(dto.rmItemId(), dto.productName());
            String externalId = dto.scNumber() + ":" + itemPart;
            return prepareCandidate(RmEntityType.MATERIAL_ISSUE, externalId, dto.scNumber(), dto, item.rawPayload());
        });
    }

    public int upsertVendorDcsBatch(List<RmMappedItem<VendorReturnNotice>> items) {
        return upsertBatch(RmEntityType.VENDOR_DC, items, item -> {
            VendorReturnNotice dto = item.dto();
            String dcPart = nonBlankOrFallback(dto.rmDcId(), dto.dcNumber());
            String itemPart = nonBlankOrFallback(dto.rmItemId(), dto.productName());
            String externalId = dcPart + ":" + itemPart;
            return prepareCandidate(RmEntityType.VENDOR_DC, externalId, dto.dcNumber(), dto, item.rawPayload());
        });
    }

    public int upsertEcrIssuesBatch(List<RmMappedItem<EcrReplacementIssueNotice>> items) {
        return upsertBatch(RmEntityType.ECR_ISSUE, items, item -> {
            EcrReplacementIssueNotice dto = item.dto();
            return prepareCandidate(RmEntityType.ECR_ISSUE, dto.reportNumber(), dto.reportNumber(), dto, item.rawPayload());
        });
    }

    @Transactional
    public int purgeExpiredRawPayloads(Instant cutoff) {
        Objects.requireNonNull(cutoff, "cutoff must not be null");
        return inboxRepository.nullRawPayloadOlderThan(cutoff);
    }

    private <T> int upsertBatch(
            RmEntityType entityType,
            List<RmMappedItem<T>> items,
            Function<RmMappedItem<T>, PreparedCandidate> mapper) {
        if (items == null || items.isEmpty()) {
            return 0;
        }
        int totalWritten = 0;
        for (int start = 0; start < items.size(); start += BATCH_CHUNK_SIZE) {
            int end = Math.min(start + BATCH_CHUNK_SIZE, items.size());
            List<RmMappedItem<T>> slice = items.subList(start, end);
            List<PreparedCandidate> candidates = new ArrayList<>(slice.size());
            for (RmMappedItem<T> item : slice) {
                candidates.add(mapper.apply(item));
            }
            if (transactionTemplate != null) {
                Integer written = transactionTemplate.execute(status -> processChunk(entityType, candidates));
                totalWritten += written != null ? written : 0;
            } else {
                totalWritten += processChunk(entityType, candidates);
            }
        }
        return totalWritten;
    }

    private int processChunk(RmEntityType entityType, List<PreparedCandidate> rawCandidates) {
        // Deduplicate by externalId within the chunk (latest wins)
        Map<String, PreparedCandidate> deduped = new LinkedHashMap<>();
        for (PreparedCandidate c : rawCandidates) {
            deduped.put(c.externalId(), c);
        }
        List<String> externalIds = new ArrayList<>(deduped.keySet());
        List<RmInboxRepository.ExistingInboxRow> existingRows =
                inboxRepository.findExistingByExternalIds(entityType, externalIds);

        Map<String, Map<String, UUID>> existingByExternalAndHash = new HashMap<>();
        Set<String> externalIdsWithExisting = new LinkedHashSet<>();
        for (RmInboxRepository.ExistingInboxRow row : existingRows) {
            externalIdsWithExisting.add(row.externalId());
            existingByExternalAndHash
                    .computeIfAbsent(row.externalId(), k -> new HashMap<>())
                    .put(row.payloadHash(), row.id());
        }

        Instant now = clock.instant();
        List<UUID> idsToTouch = new ArrayList<>();
        List<String> externalIdsToSupersede = new ArrayList<>();
        List<RmInboxEvent> eventsToInsert = new ArrayList<>();

        for (PreparedCandidate c : deduped.values()) {
            Map<String, UUID> hashes = existingByExternalAndHash.get(c.externalId());
            UUID matchingId = hashes != null ? hashes.get(c.payloadHash()) : null;
            if (matchingId != null) {
                idsToTouch.add(matchingId);
            } else {
                if (externalIdsWithExisting.contains(c.externalId())) {
                    externalIdsToSupersede.add(c.externalId());
                }
                eventsToInsert.add(RmInboxEvent.createPending(
                        UUID.randomUUID(),
                        entityType,
                        c.externalId(),
                        c.externalRef(),
                        c.payloadHash(),
                        c.normalizedJson(),
                        c.rawJson(),
                        now));
            }
        }

        if (!idsToTouch.isEmpty()) {
            inboxRepository.touchLastSeenBatch(idsToTouch, now);
        }
        if (!externalIdsToSupersede.isEmpty()) {
            inboxRepository.markPendingAsSupersededBatch(entityType, externalIdsToSupersede, SUPERSEDED_REASON);
        }
        if (!eventsToInsert.isEmpty()) {
            return inboxRepository.insertBatchIgnoreConflicts(eventsToInsert);
        }
        return 0;
    }

    private PreparedCandidate prepareCandidate(
            RmEntityType entityType,
            String externalId,
            String externalRef,
            Object dto,
            Object rawPayload) {
        String normalizedJson = canonicalMapper.writeValueAsString(dto);
        String rawJson = canonicalMapper.writeValueAsString(rawPayload);
        String hash = sha256Hex(normalizedJson + "\n" + rawJson);
        return new PreparedCandidate(entityType, externalId, externalRef, hash, normalizedJson, rawJson);
    }

    static String sha256Hex(String input) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            byte[] digest = md.digest(input.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest);
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException("SHA-256 not available", ex);
        }
    }

    private static String nonBlankOrFallback(String primary, String fallback) {
        return (primary != null && !primary.isBlank()) ? primary : fallback;
    }

    private record PreparedCandidate(
            RmEntityType entityType,
            String externalId,
            String externalRef,
            String payloadHash,
            String normalizedJson,
            String rawJson) {
    }
}
