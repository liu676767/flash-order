package com.flashorder.inventory;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

import java.util.regex.Pattern;
import java.util.concurrent.atomic.AtomicBoolean;

@RestController
@RequestMapping("/inventory")
class InventoryController {
    private static final Pattern ID = Pattern.compile("[A-Za-z0-9_-]{1,64}");
    private final InventoryService service;
    private final String delayedOrderId;
    private final long delayMillis;
    private final AtomicBoolean delayUsed = new AtomicBoolean();

    InventoryController(InventoryService service,
                        @Value("${inventory.demo-delay-order-id}") String delayedOrderId,
                        @Value("${inventory.demo-delay-ms}") long delayMillis) {
        this.service = service;
        this.delayedOrderId = delayedOrderId;
        this.delayMillis = delayMillis;
    }

    @PutMapping("/reservations/{orderId}")
    Reservation reserve(@PathVariable String orderId, @RequestBody ReserveRequest request) {
        if (!ID.matcher(orderId).matches() || request.sku() == null || !ID.matcher(request.sku()).matches()
                || request.quantity() < 1) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid orderId, sku or quantity");
        }
        Reservation result = service.reserve(orderId, request.sku(), request.quantity());
        // The transaction has already committed when the service call returns.
        if (orderId.equals(delayedOrderId) && result.status() == Reservation.Status.RESERVED
                && delayUsed.compareAndSet(false, true)) {
            try {
                Thread.sleep(delayMillis);
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
            }
        }
        return result;
    }

    @GetMapping("/stock/{sku}")
    Stock stock(@PathVariable String sku) {
        return service.stock(sku);
    }

    @GetMapping("/reservations/{orderId}")
    Reservation reservation(@PathVariable String orderId) {
        return service.settle(orderId, Reservation.Status.EXPIRED);
    }

    @PostMapping("/reservations/{orderId}/confirm")
    Reservation confirm(@PathVariable String orderId) {
        return service.settle(orderId, Reservation.Status.CONFIRMED);
    }

    @PostMapping("/reservations/{orderId}/cancel")
    Reservation cancel(@PathVariable String orderId) {
        return service.settle(orderId, Reservation.Status.CANCELLED);
    }

    record ReserveRequest(String sku, int quantity) {
    }
}
