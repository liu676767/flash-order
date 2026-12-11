package com.flashorder.inventory;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import static com.flashorder.inventory.Reservation.Status.*;

@Service
class InventoryService {
    private final InventoryMapper mapper;
    private final int holdSeconds;

    InventoryService(InventoryMapper mapper, @Value("${inventory.hold-seconds}") int holdSeconds) {
        if (holdSeconds <= 0) {
            throw new IllegalArgumentException("inventory.hold-seconds must be positive");
        }
        this.mapper = mapper;
        this.holdSeconds = holdSeconds;
    }

    @Transactional
    public Reservation reserve(String orderId, String sku, int quantity) {
        // Claim the unique order ID before touching stock. A concurrent retry waits here.
        mapper.putReservation(orderId, sku, quantity);
        Reservation reservation = mapper.lockReservation(orderId);
        if (!reservation.sku().equals(sku) || reservation.quantity() != quantity) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "orderId already belongs to a different request");
        }
        if (reservation.status() != PENDING) {
            return settleLocked(reservation, EXPIRED);
        }
        if (mapper.reserveStock(sku, quantity) == 1) {
            mapper.markReserved(orderId, holdSeconds);
        } else {
            mapper.markRejected(orderId, mapper.findStock(sku) == null ? SKU_NOT_FOUND : SOLD_OUT);
        }
        return mapper.lockReservation(orderId);
    }

    @Transactional
    public Reservation settle(String orderId, Reservation.Status requested) {
        Reservation reservation = mapper.lockReservation(orderId);
        if (reservation == null) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Reservation does not exist");
        }
        return settleLocked(reservation, requested);
    }

    private Reservation settleLocked(Reservation reservation, Reservation.Status requested) {
        if (reservation.status() != RESERVED
                || mapper.settleReservation(reservation.orderId(), requested) == 0) {
            return reservation;
        }
        Reservation settled = mapper.lockReservation(reservation.orderId());
        if (mapper.settleStock(settled.sku(), settled.quantity(), settled.status() == CONFIRMED) != 1) {
            throw new IllegalStateException("Reserved stock is missing for order " + settled.orderId());
        }
        return settled;
    }

    public Stock stock(String sku) {
        Stock stock = mapper.findStock(sku);
        if (stock == null) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Stock does not exist");
        }
        return stock;
    }
}
