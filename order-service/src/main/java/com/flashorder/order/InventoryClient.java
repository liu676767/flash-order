package com.flashorder.order;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import org.springframework.web.server.ResponseStatusException;

import java.net.http.HttpClient;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;

@Component
class InventoryClient {
    private final RestClient client;

    InventoryClient(@Value("${orders.inventory-url}") String baseUrl,
                    @Value("${orders.inventory-timeout-ms}") long timeoutMillis) {
        Duration timeout = Duration.ofMillis(timeoutMillis);
        HttpClient http = HttpClient.newBuilder().connectTimeout(timeout).build();
        JdkClientHttpRequestFactory requests = new JdkClientHttpRequestFactory(http);
        requests.setReadTimeout(timeout);
        client = RestClient.builder().baseUrl(baseUrl).requestFactory(requests).build();
    }

    Result reserve(PurchaseOrder order) {
        return send(client.put().uri("/inventory/reservations/{id}", order.orderId())
                .contentType(MediaType.APPLICATION_JSON)
                .body(Map.of("sku", order.sku(), "quantity", order.quantity())));
    }

    Result find(String orderId) {
        return send(client.get().uri("/inventory/reservations/{id}", orderId));
    }

    Result settle(String orderId, String action) {
        return send(client.post().uri("/inventory/reservations/{id}/{action}", orderId, action));
    }

    private Result send(RestClient.RequestHeadersSpec<?> request) {
        try {
            Result result = request.retrieve().body(Result.class);
            if (result == null) {
                throw new RestClientException("Empty inventory response");
            }
            return result;
        } catch (HttpClientErrorException.Conflict conflict) {
            return new Result(PurchaseOrder.Status.INVENTORY_CONFLICT, null);
        } catch (RestClientException unavailable) {
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE,
                    "Inventory result unavailable. Retry with the same orderId.");
        }
    }

    record Result(PurchaseOrder.Status status, Instant expiresAt) {
    }
}
