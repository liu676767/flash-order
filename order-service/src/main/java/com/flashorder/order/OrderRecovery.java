package com.flashorder.order;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;

@Component
class OrderRecovery {
    private static final Logger log = LoggerFactory.getLogger(OrderRecovery.class);
    private final OrderMapper mapper;
    private final OrderService orders;

    OrderRecovery(OrderMapper mapper, OrderService orders) {
        this.mapper = mapper;
        this.orders = orders;
    }

    @Scheduled(fixedDelayString = "${orders.recovery-interval-ms}")
    void recoverDueOrders() {
        for (String orderId : mapper.dueOrders()) {
            if (mapper.deferNextCheck(orderId) == 0) {
                continue;
            }
            try {
                orders.advance(orders.find(orderId));
            } catch (ResponseStatusException failure) {
                if (failure.getStatusCode() != HttpStatus.SERVICE_UNAVAILABLE) {
                    throw failure;
                }
                log.warn("Inventory unavailable while recovering order {}", orderId);
                return;
            }
        }
    }
}
