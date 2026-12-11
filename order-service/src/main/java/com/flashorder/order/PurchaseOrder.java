package com.flashorder.order;

import java.time.Instant;

public record PurchaseOrder(String orderId, String sku, int quantity, Status status, Instant expiresAt) {
    public enum Status {
        PENDING_RESERVATION, RESERVED, CONFIRMING, CANCELLING,
        SOLD_OUT, SKU_NOT_FOUND, CONFIRMED, CANCELLED, EXPIRED, INVENTORY_CONFLICT
    }
}
