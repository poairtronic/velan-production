package com.velan.production.vendor.internal.infrastructure;

import com.velan.production.vendor.internal.application.VendorRequestService;
import java.util.Objects;
import java.util.concurrent.locks.ReentrantLock;
import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

@Component
@ConditionalOnProperty(prefix = "app.scheduling", name = "enabled", havingValue = "true", matchIfMissing = true)
public class VendorRequestScheduler {

    private final VendorRequestService vendorRequestService;
    private final ReentrantLock dispatchLock = new ReentrantLock();
    private final ReentrantLock pollLock = new ReentrantLock();

    public VendorRequestScheduler(VendorRequestService vendorRequestService) {
        this.vendorRequestService = Objects.requireNonNull(vendorRequestService, "vendorRequestService must not be null");
    }

    @Scheduled(fixedDelayString = "${app.integration.ecr.poll-interval:PT10S}")
    @SchedulerLock(name = "vendorRequestOutboxDispatch", lockAtMostFor = "PT5M", lockAtLeastFor = "PT1S")
    public void dispatchOutbox() {
        if (!vendorRequestService.isVendorRequestEnabled()) {
            return;
        }
        if (!dispatchLock.tryLock()) {
            return;
        }
        try {
            vendorRequestService.dispatchOutboxBatch();
        } finally {
            dispatchLock.unlock();
        }
    }

    @Scheduled(fixedDelayString = "${app.integration.rm.vendor-request-poll-interval:PT60S}")
    @SchedulerLock(name = "vendorRequestStatusPoll", lockAtMostFor = "PT5M", lockAtLeastFor = "PT5S")
    public void pollStatus() {
        if (!vendorRequestService.isVendorRequestEnabled()) {
            return;
        }
        if (!pollLock.tryLock()) {
            return;
        }
        try {
            vendorRequestService.pollStatusOnce();
        } finally {
            pollLock.unlock();
        }
    }
}
