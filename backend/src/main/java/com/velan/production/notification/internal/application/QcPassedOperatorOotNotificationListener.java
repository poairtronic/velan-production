package com.velan.production.notification.internal.application;

import com.velan.production.notification.api.NotificationProducerPort;
import com.velan.production.notification.api.NotificationRecipientResolverPort;
import com.velan.production.notification.api.domain.NotificationEventType;
import com.velan.production.notification.api.domain.NotificationPriority;
import com.velan.production.quality.api.QcPassedOperatorOotEvent;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;

@Component
public class QcPassedOperatorOotNotificationListener {

    private static final Logger log = LoggerFactory.getLogger(QcPassedOperatorOotNotificationListener.class);

    private final NotificationProducerPort producer;

    public QcPassedOperatorOotNotificationListener(NotificationProducerPort producer) {
        this.producer = producer;
    }

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void onQcPassedOperatorOot(QcPassedOperatorOotEvent event) {
        try {
            String serial = event.serialNumber() != null ? event.serialNumber() : event.pieceId().toString();
            producer.publish(new NotificationProducerPort.NotificationCommand(
                    NotificationEventType.QC_PASSED_OPERATOR_OOT,
                    NotificationPriority.HIGH,
                    "QC Passed with Operator Out-of-Tolerance",
                    "Piece " + serial + " passed QC, but " + event.outOfToleranceCount()
                            + " operator tolerance value(s) were outside Min/Max.",
                    "PIECE_OPERATION",
                    event.pieceOperationId(),
                    "QC_PASSED_OPERATOR_OOT:" + event.pieceOperationId(),
                    Map.of(
                            "scId", event.scId().toString(),
                            "scProductId", event.scProductId().toString(),
                            "pieceId", event.pieceId().toString(),
                            "pieceOperationId", event.pieceOperationId().toString(),
                            "snapshotStepId", event.snapshotStepId().toString(),
                            "serialNumber", serial,
                            "outOfToleranceCount", event.outOfToleranceCount()
                    ),
                    NotificationRecipientResolverPort.RecipientScope.global()
            ));
        } catch (Exception ex) {
            log.error("Failed to publish QC_PASSED_OPERATOR_OOT notification for pieceOperationId={}",
                    event.pieceOperationId(), ex);
        }
    }
}
