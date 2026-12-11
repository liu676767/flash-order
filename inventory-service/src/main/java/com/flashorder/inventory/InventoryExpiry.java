package com.flashorder.inventory;

import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

@Component
class InventoryExpiry {
    private final InventoryMapper mapper;
    private final InventoryService inventory;

    InventoryExpiry(InventoryMapper mapper, InventoryService inventory) {
        this.mapper = mapper;
        this.inventory = inventory;
    }

    @Scheduled(fixedDelayString = "${inventory.expiry-interval-ms}")
    void releaseExpiredReservations() {
        for (String orderId : mapper.expiredOrders()) {
            inventory.settle(orderId, Reservation.Status.EXPIRED);
        }
    }
}
