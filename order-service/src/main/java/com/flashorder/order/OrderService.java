package com.flashorder.order;

import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

import static com.flashorder.order.PurchaseOrder.Status.*;

@Service
class OrderService {
    private final OrderMapper mapper;
    private final InventoryClient inventory;

    OrderService(OrderMapper mapper, InventoryClient inventory) {
        this.mapper = mapper;
        this.inventory = inventory;
    }

    public PurchaseOrder place(String orderId, String sku, int quantity) {
        // Persist the order ID before making any HTTP call. No DB transaction spans both services.
        mapper.putOrder(orderId, sku, quantity);
        PurchaseOrder order = find(orderId);
        if (!order.sku().equals(sku) || order.quantity() != quantity) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "orderId already belongs to a different request");
        }
        if (order.status() != PENDING_RESERVATION) {
            return order;
        }
        return advance(order);
    }

    public PurchaseOrder settle(String orderId, PurchaseOrder.Status intent) {
        PurchaseOrder order = find(orderId);
        if (order.status() == RESERVED) {
            mapper.beginSettlement(orderId, intent);
            order = find(orderId);
        }
        if (order.status() == intent) {
            return advance(order);
        }
        if (order.status() == PENDING_RESERVATION || order.status() == CONFIRMING || order.status() == CANCELLING) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Another order operation is pending");
        }
        return order;
    }

    public PurchaseOrder find(String orderId) {
        PurchaseOrder order = mapper.find(orderId);
        if (order == null) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Order does not exist");
        }
        return order;
    }

    PurchaseOrder advance(PurchaseOrder order) {
        InventoryClient.Result result = switch (order.status()) {
            case PENDING_RESERVATION -> inventory.reserve(order);
            case CONFIRMING -> inventory.settle(order.orderId(), "confirm");
            case CANCELLING -> inventory.settle(order.orderId(), "cancel");
            case RESERVED -> inventory.find(order.orderId());
            default -> null;
        };
        if (result != null && result.status() != order.status()) {
            // Ignore late HTTP responses when a competing call already advanced the order.
            mapper.recordResult(order.orderId(), order.status(), result.status(), result.expiresAt());
        }
        return find(order.orderId());
    }
}
