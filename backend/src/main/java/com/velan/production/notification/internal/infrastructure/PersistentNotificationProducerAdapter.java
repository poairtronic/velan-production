package com.velan.production.notification.internal.infrastructure;

import tools.jackson.core.JacksonException;
import tools.jackson.databind.ObjectMapper;
import com.velan.production.notification.api.EmailOutboxEnqueuePort;
import com.velan.production.notification.api.domain.NotificationPriority;
import com.velan.production.notification.api.NotificationProducerPort;
import com.velan.production.notification.api.NotificationProperties;
import com.velan.production.notification.api.NotificationRecipientResolverPort;
import com.velan.production.notification.api.NotificationRepositoryPort;
import com.velan.production.notification.internal.api.NotificationSseService;
import com.velan.production.notification.internal.application.NotificationPriorityResolver;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.UUID;

@Component
@ConditionalOnProperty(prefix = "app.notifications", name = "enabled", havingValue = "true")
public class PersistentNotificationProducerAdapter implements NotificationProducerPort {

    private final NotificationRecipientResolverPort recipientResolver;
    private final NotificationRepositoryPort repository;
    private final NotificationProperties properties;
    private final ObjectMapper objectMapper;
    private final Clock clock;
    private final EmailOutboxEnqueuePort emailOutboxEnqueuePort;
    private final NotificationSseService sseService;

    public PersistentNotificationProducerAdapter(
            NotificationRecipientResolverPort recipientResolver,
            NotificationRepositoryPort repository,
            NotificationProperties properties,
            ObjectMapper objectMapper,
            Clock clock) {
        this(recipientResolver, repository, properties, objectMapper, clock, null, (NotificationSseService) null);
    }

    public PersistentNotificationProducerAdapter(
            NotificationRecipientResolverPort recipientResolver,
            NotificationRepositoryPort repository,
            NotificationProperties properties,
            ObjectMapper objectMapper,
            Clock clock,
            EmailOutboxEnqueuePort emailOutboxEnqueuePort) {
        this(recipientResolver, repository, properties, objectMapper, clock, emailOutboxEnqueuePort, (NotificationSseService) null);
    }

    public PersistentNotificationProducerAdapter(
            NotificationRecipientResolverPort recipientResolver,
            NotificationRepositoryPort repository,
            NotificationProperties properties,
            ObjectMapper objectMapper,
            Clock clock,
            EmailOutboxEnqueuePort emailOutboxEnqueuePort,
            NotificationSseService sseService) {
        this.recipientResolver = recipientResolver;
        this.repository = repository;
        this.properties = properties != null ? properties : NotificationProperties.defaults();
        this.objectMapper = objectMapper;
        this.clock = clock != null ? clock : Clock.systemUTC();
        this.emailOutboxEnqueuePort = emailOutboxEnqueuePort;
        this.sseService = sseService;
    }

    @Autowired
    public PersistentNotificationProducerAdapter(
            NotificationRecipientResolverPort recipientResolver,
            NotificationRepositoryPort repository,
            NotificationProperties properties,
            ObjectMapper objectMapper,
            Clock clock,
            ObjectProvider<EmailOutboxEnqueuePort> emailOutboxEnqueuePortProvider,
            ObjectProvider<NotificationSseService> sseServiceProvider) {
        this(
                recipientResolver,
                repository,
                properties,
                objectMapper,
                clock,
                emailOutboxEnqueuePortProvider != null ? emailOutboxEnqueuePortProvider.getIfAvailable() : null,
                sseServiceProvider != null ? sseServiceProvider.getIfAvailable() : null);
    }

    @Override
    public void publish(NotificationCommand command) {
        Set<UUID> recipients = recipientResolver.resolveRecipients(command.eventType(), command.scope());
        if (recipients == null || recipients.isEmpty()) {
            return;
        }
        Instant now = clock.instant();
        Instant expiresAt = now.plus(properties.retentionDays(), ChronoUnit.DAYS);
        NotificationPriority resolvedPriority = NotificationPriorityResolver.resolveHighest(
                repository.findEnabledRulePriorities(command.eventType()),
                command.priority());
        String metadataJson = toJson(command.metadata());
        NotificationRepositoryPort.NotificationRecord record = new NotificationRepositoryPort.NotificationRecord(
                UUID.randomUUID(),
                command.eventType(),
                resolvedPriority,
                command.title(),
                command.body(),
                command.linkType(),
                command.linkTargetId(),
                command.dedupeKey(),
                metadataJson,
                now,
                expiresAt
        );
        ArrayList<UUID> recipientList = new ArrayList<>(recipients);
        List<UUID> insertedRecipients = repository.insertNotificationReturningInsertedRecipients(record, recipientList);
        if (insertedRecipients == null || insertedRecipients.isEmpty()) {
            return;
        }
        if (emailOutboxEnqueuePort != null) {
            emailOutboxEnqueuePort.enqueueForNotification(record, insertedRecipients);
        }
        NotificationSseService.signalUnreadChangedAfterCommit(sseService, insertedRecipients);
    }

    private String toJson(Object metadata) {
        if (metadata == null) {
            return null;
        }
        try {
            return objectMapper.writeValueAsString(metadata);
        } catch (JacksonException e) {
            return null;
        }
    }
}
