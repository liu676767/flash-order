package com.flashorder.inventory;

import java.time.Instant;

public record Reservation(String orderId, String sku, int quantity, Status status, Instant expiresAt) {
    public enum Status {
        PENDING, RESERVED, SOLD_OUT, SKU_NOT_FOUND, CONFIRMED, CANCELLED, EXPIRED
    }
}
