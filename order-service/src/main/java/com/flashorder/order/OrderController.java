package com.flashorder.order;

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

@RestController
@RequestMapping("/orders")
class OrderController {
    private static final Pattern ID = Pattern.compile("[A-Za-z0-9_-]{1,64}");
    private final OrderService service;

    OrderController(OrderService service) {
        this.service = service;
    }

    @PutMapping("/{orderId}")
    PurchaseOrder place(@PathVariable String orderId, @RequestBody PlaceRequest request) {
        if (!ID.matcher(orderId).matches() || request.sku() == null || !ID.matcher(request.sku()).matches()
                || request.quantity() < 1) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid orderId, sku or quantity");
        }
        return service.place(orderId, request.sku(), request.quantity());
    }

    @GetMapping("/{orderId}")
    PurchaseOrder find(@PathVariable String orderId) {
        return service.find(orderId);
    }

    @PostMapping("/{orderId}/confirm")
    PurchaseOrder confirm(@PathVariable String orderId) {
        return service.settle(orderId, PurchaseOrder.Status.CONFIRMING);
    }

    @PostMapping("/{orderId}/cancel")
    PurchaseOrder cancel(@PathVariable String orderId) {
        return service.settle(orderId, PurchaseOrder.Status.CANCELLING);
    }

    record PlaceRequest(String sku, int quantity) {
    }
}
