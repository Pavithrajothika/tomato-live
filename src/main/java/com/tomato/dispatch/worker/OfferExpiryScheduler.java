package com.tomato.dispatch.worker;

import com.tomato.dispatch.service.DispatchService;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * Periodically expires overdue rider offers and triggers re-dispatch to the next eligible rider.
 */
@Component
public class OfferExpiryScheduler {

    private final DispatchService dispatchService;

    public OfferExpiryScheduler(DispatchService dispatchService) {
        this.dispatchService = dispatchService;
    }

    @Scheduled(fixedDelayString = "${app.dispatch.offer-expiry-poll-ms:2000}")
    public void expireOffers() {
        dispatchService.expireOverdueOffers();
    }
}
