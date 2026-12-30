package com.velan.production.notification.internal.application;

import com.velan.production.notification.api.domain.NotificationEventType;
import com.velan.production.notification.api.domain.NotificationPriority;
import com.velan.production.notification.api.NotificationProducerPort;
import com.velan.production.notification.api.NotificationRecipientResolverPort;
import com.velan.production.vendor.api.VendorDcAttentionRaisedEvent;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;

import java.util.Map;

@Component
public class VendorDcAttentionNotificationListener {

    private static final Logger log = LoggerFactory.getLogger(VendorDcAttentionNotificationListener.class);

    private final NotificationProducerPort producer;

    public VendorDcAttentionNotificationListener(NotificationProducerPort producer) {
        this.producer = producer;
    }

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void onVendorDcAttentionRaised(VendorDcAttentionRaisedEvent event) {
        try {
            producer.publish(new NotificationProducerPort.NotificationCommand(
                    NotificationEventType.VENDOR_DC_ATTENTION,
                    NotificationPriority.HIGH,
                    "Vendor DC Attention Required",
                    event.attentionCount() + " vendor DC attention item(s) raised.",
                    "SIZE_CARD",
                    event.scId(),
                    "VENDOR_DC_ATTENTION:" + event.scId() + ":" + event.runId(),
                    Map.of(
                            "scId", event.scId().toString(),
                            "attentionCount", event.attentionCount()
                    ),
                    // Intentionally global: vendor DC attention includes SC-level/unmatched lines
                    // with no single sectionId; noisy QC users can be muted via admin policy/overrides.
                    NotificationRecipientResolverPort.RecipientScope.global()
            ));
        } catch (Exception ex) {
            log.error("Failed to publish VENDOR_DC_ATTENTION notification for scId={}", event.scId(), ex);
        }
    }
}
