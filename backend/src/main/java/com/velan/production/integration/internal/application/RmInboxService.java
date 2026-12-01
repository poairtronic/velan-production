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
import java.util.HexFormat;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.MapperFeature;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.SerializationFeature;
import tools.jackson.databind.json.JsonMapper;

/**
 * Idempotent inbox upsert service using canonical sorted-key SHA-256 hashing.
 * Only writes to {@code rm_inbox_events}; never touches Phase 1–12 tables.
 */
@Service
public class RmInboxService {

    static final String SUPERSEDED_REASON = "Superseded by newer payload";

    private final RmInboxRepository inboxRepository;
    private final ObjectMapper canonicalMapper;
    private final Clock clock;

    public RmInboxService(RmInboxRepository inboxRepository, ObjectProvider<Clock> clockProvider) {
        this.inboxRepository = Objects.requireNonNull(inboxRepository, "inboxRepository must not be null");
        this.clock = clockProvider.getIfAvailable(Clock::systemUTC);
        this.canonicalMapper = JsonMapper.builder()
                .configure(MapperFeature.SORT_PROPERTIES_ALPHABETICALLY, true)
                .configure(SerializationFeature.ORDER_MAP_ENTRIES_BY_KEYS, true)
                .build();
    }

    @Transactional
    public boolean upsertSizeCard(RmMappedItem<SizeCardIntakeNotice> item) {
        SizeCardIntakeNotice dto = item.dto();
        String externalId = nonBlankOrFallback(dto.rmScId(), dto.sizeCardNo());
        return upsert(RmEntityType.SC, externalId, dto.sizeCardNo(), dto, item.rawPayload());
    }

    @Transactional
    public boolean upsertMaterialIssue(RmMappedItem<MaterialIssueNotice> item) {
        MaterialIssueNotice dto = item.dto();
        String itemPart = nonBlankOrFallback(dto.rmItemId(), dto.productName());
        String externalId = dto.scNumber() + ":" + itemPart;
        return upsert(RmEntityType.MATERIAL_ISSUE, externalId, dto.scNumber(), dto, item.rawPayload());
    }

    @Transactional
    public boolean upsertVendorDc(RmMappedItem<VendorReturnNotice> item) {
        VendorReturnNotice dto = item.dto();
        String dcPart = nonBlankOrFallback(dto.rmDcId(), dto.dcNumber());
        String itemPart = nonBlankOrFallback(dto.rmItemId(), dto.productName());
        String externalId = dcPart + ":" + itemPart;
        return upsert(RmEntityType.VENDOR_DC, externalId, dto.dcNumber(), dto, item.rawPayload());
    }

    @Transactional
    public boolean upsertEcrIssue(RmMappedItem<EcrReplacementIssueNotice> item) {
        EcrReplacementIssueNotice dto = item.dto();
        return upsert(RmEntityType.ECR_ISSUE, dto.reportNumber(), dto.reportNumber(), dto, item.rawPayload());
    }

    @Transactional
    public int purgeExpiredRawPayloads(Instant cutoff) {
        Objects.requireNonNull(cutoff, "cutoff must not be null");
        return inboxRepository.nullRawPayloadOlderThan(cutoff);
    }

    private boolean upsert(
            RmEntityType entityType,
            String externalId,
            String externalRef,
            Object dto,
            Object rawPayload) {
        String normalizedJson = canonicalMapper.writeValueAsString(dto);
        String rawJson = canonicalMapper.writeValueAsString(rawPayload);
        String hash = sha256Hex(normalizedJson);
        Instant now = clock.instant();

        Optional<UUID> existingId = inboxRepository.findIdByEntityAndHash(entityType, externalId, hash);
        if (existingId.isPresent()) {
            inboxRepository.touchLastSeen(existingId.get(), now);
            return false;
        }

        inboxRepository.markPendingAsSuperseded(entityType, externalId, SUPERSEDED_REASON);
        RmInboxEvent event = RmInboxEvent.createPending(
                UUID.randomUUID(),
                entityType,
                externalId,
                externalRef,
                hash,
                normalizedJson,
                rawJson,
                now);
        inboxRepository.insert(event);
        return true;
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
}
