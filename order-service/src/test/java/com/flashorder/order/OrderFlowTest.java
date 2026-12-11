package com.flashorder.order;

import com.flashorder.inventory.InventoryApplication;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.web.server.servlet.context.ServletWebServerApplicationContext;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.HttpServerErrorException;
import org.springframework.web.client.RestClient;
import tools.jackson.databind.JsonNode;

import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;
import static org.awaitility.Awaitility.await;

@TestInstance(TestInstance.Lifecycle.PER_CLASS)
@EnabledIfEnvironmentVariable(named = "INVENTORY_DB_URL", matches = ".+")
@EnabledIfEnvironmentVariable(named = "ORDER_DB_URL", matches = ".+")
class OrderFlowTest {
    private final String delayedOrder = id();
    private ServletWebServerApplicationContext inventory;
    private ServletWebServerApplicationContext orders;
    private RestClient inventoryClient;
    private RestClient orderClient;

    @BeforeAll
    void startServices() {
        startInventory(0);
        startOrders();
    }

    private void startInventory(int port) {
        inventory = (ServletWebServerApplicationContext) new SpringApplicationBuilder(InventoryApplication.class)
                .run("--spring.config.name=inventory", "--server.port=" + port,
                        "--inventory.demo-delay-order-id=" + delayedOrder, "--inventory.demo-delay-ms=3200",
                        "--inventory.hold-seconds=5", "--inventory.expiry-interval-ms=100");
        inventoryClient = RestClient.create("http://127.0.0.1:" + inventory.getWebServer().getPort());
    }

    private void startOrders() {
        orders = (ServletWebServerApplicationContext) new SpringApplicationBuilder(OrderApplication.class)
                .run("--spring.config.name=orders", "--server.port=0",
                        "--orders.inventory-url=http://127.0.0.1:" + inventory.getWebServer().getPort(),
                        "--orders.inventory-timeout-ms=1200", "--orders.recovery-interval-ms=150");
        orderClient = RestClient.create("http://127.0.0.1:" + orders.getWebServer().getPort());
    }

    @AfterAll
    void stopServices() {
        if (orders != null) {
            orders.close();
        }
        if (inventory != null) {
            inventory.close();
        }
    }

    @Test
    void committedReservationSurvivesHttpTimeoutAndOrderRetry() {
        String sku = seed(2);
        assertThatExceptionOfType(HttpServerErrorException.class)
                .isThrownBy(() -> place(delayedOrder, sku))
                .satisfies(error -> assertThat(error.getStatusCode()).isEqualTo(HttpStatus.SERVICE_UNAVAILABLE));
        assertThat(order(delayedOrder).path("status").asString()).isEqualTo("PENDING_RESERVATION");
        assertThat(stock(sku).path("reserved").asInt()).isEqualTo(1);
        assertThat(place(delayedOrder, sku).path("status").asString()).isEqualTo("RESERVED");
        assertThat(stock(sku).path("available").asInt()).isEqualTo(1);
        assertThat(stock(sku).path("reserved").asInt()).isEqualTo(1);
    }

    @Test
    void confirmationAndCancellationCanOnlySettleStockOnce() throws Exception {
        String sku = seed(1);
        String orderId = id();
        assertThat(status(place(orderId, sku))).isEqualTo("RESERVED");
        try (var pool = Executors.newFixedThreadPool(2)) {
            CountDownLatch start = new CountDownLatch(1);
            var confirm = pool.submit(() -> raceAction(start, orderId, "confirm"));
            var cancel = pool.submit(() -> raceAction(start, orderId, "cancel"));
            start.countDown();
            String confirmResult = confirm.get(5, TimeUnit.SECONDS);
            String cancelResult = cancel.get(5, TimeUnit.SECONDS);
            String winner = status(order(orderId));
            assertThat(winner).isIn("CONFIRMED", "CANCELLED");
            assertThat(confirmResult).isIn(winner, "CONFLICT");
            assertThat(cancelResult).isIn(winner, "CONFLICT");
            assertThat(status(action(orderId, "confirm"))).isEqualTo(winner);
            assertThatSettledStock(sku, winner);
        }
    }

    @Test
    void expiredReservationReturnsStockAndUpdatesTheOrder() {
        String sku = seed(1);
        String orderId = id();
        assertThat(status(place(orderId, sku))).isEqualTo("RESERVED");
        await().atMost(Duration.ofSeconds(12))
                .untilAsserted(() -> assertThat(status(order(orderId))).isEqualTo("EXPIRED"));
        assertThatSettledStock(sku, "EXPIRED");
        assertThat(status(action(orderId, "confirm"))).isEqualTo("EXPIRED");
        assertThat(status(place(id(), sku))).isEqualTo("RESERVED");
    }

    @Test
    void confirmationNearTheDeadlineAndExpirySettleStockOnce() throws Exception {
        String sku = seed(1);
        String orderId = id();
        JsonNode reservation = place(orderId, sku);
        Instant expiresAt = Instant.parse(reservation.path("expiresAt").asString());
        long waitMillis = Duration.between(Instant.now(), expiresAt).toMillis();
        Thread.sleep(Math.max(0, waitMillis));
        try (var pool = Executors.newFixedThreadPool(2)) {
            CountDownLatch start = new CountDownLatch(1);
            var confirm = pool.submit(() -> {
                start.await();
                return status(inventoryClient.post().uri("/inventory/reservations/{id}/confirm", orderId)
                        .retrieve().body(JsonNode.class));
            });
            var expire = pool.submit(() -> {
                start.await();
                return status(inventoryClient.get().uri("/inventory/reservations/{id}", orderId)
                        .retrieve().body(JsonNode.class));
            });
            start.countDown();
            String outcome = confirm.get(5, TimeUnit.SECONDS);
            assertThat(outcome).isIn("CONFIRMED", "EXPIRED");
            assertThat(expire.get(5, TimeUnit.SECONDS)).isIn("RESERVED", outcome);
            await().atMost(Duration.ofSeconds(10))
                    .untilAsserted(() -> assertThat(status(order(orderId))).isEqualTo(outcome));
            assertThatSettledStock(sku, outcome);
        }
    }

    @Test
    void fractionalQuantityIsRejectedBeforeAnOrderOrReservationIsCreated() {
        String sku = seed(2);
        String orderId = id();
        Map<String, Object> body = Map.of("sku", sku, "quantity", 1.5);
        assertThatExceptionOfType(HttpClientErrorException.BadRequest.class)
                .isThrownBy(() -> orderClient.put().uri("/orders/{id}", orderId)
                        .contentType(MediaType.APPLICATION_JSON).body(body).retrieve().toBodilessEntity());
        assertThatExceptionOfType(HttpClientErrorException.BadRequest.class)
                .isThrownBy(() -> inventoryClient.put().uri("/inventory/reservations/{id}", orderId)
                        .contentType(MediaType.APPLICATION_JSON).body(body).retrieve().toBodilessEntity());
        assertThat(stock(sku).path("available").asInt()).isEqualTo(2);
        assertThat(status(place(orderId, sku))).isEqualTo("RESERVED");
    }

    @Test
    void pendingOrderIsRetriedAfterServiceRestart() {
        String sku = seed(2);
        String orderId = id();
        int port = inventory.getWebServer().getPort();
        inventory.close();
        try {
            assertThatExceptionOfType(HttpServerErrorException.class)
                    .isThrownBy(() -> place(orderId, sku))
                    .satisfies(error -> assertThat(error.getStatusCode()).isEqualTo(HttpStatus.SERVICE_UNAVAILABLE));
            assertThat(status(order(orderId))).isEqualTo("PENDING_RESERVATION");
            orders.close();
        } finally {
            startInventory(port);
            if (!orders.isActive()) {
                startOrders();
            }
        }
        await().atMost(Duration.ofSeconds(14))
                .untilAsserted(() -> assertThat(status(order(orderId))).isEqualTo("RESERVED"));
        assertThat(stock(sku).path("reserved").asInt()).isEqualTo(1);
    }

    private String raceAction(CountDownLatch start, String id, String action) throws InterruptedException {
        start.await();
        try {
            return status(action(id, action));
        } catch (HttpClientErrorException.Conflict conflict) {
            return "CONFLICT";
        }
    }

    private void assertThatSettledStock(String sku, String outcome) {
        JsonNode stock = stock(sku);
        assertThat(stock.path("reserved").asInt()).isZero();
        assertThat(stock.path("sold").asInt()).isEqualTo(outcome.equals("CONFIRMED") ? 1 : 0);
        assertThat(stock.path("available").asInt()).isEqualTo(outcome.equals("CONFIRMED") ? 0 : 1);
    }

    private JsonNode action(String id, String action) {
        return orderClient.post().uri("/orders/{id}/{action}", id, action).retrieve().body(JsonNode.class);
    }

    private String status(JsonNode response) {
        return response.path("status").asString();
    }

    private JsonNode place(String id, String sku) {
        return orderClient.put().uri("/orders/{id}", id).contentType(MediaType.APPLICATION_JSON)
                .body(Map.of("sku", sku, "quantity", 1)).retrieve().body(JsonNode.class);
    }

    private JsonNode order(String id) {
        return orderClient.get().uri("/orders/{id}", id).retrieve().body(JsonNode.class);
    }

    private JsonNode stock(String sku) {
        return inventoryClient.get().uri("/inventory/stock/{sku}", sku).retrieve().body(JsonNode.class);
    }

    private String seed(int units) {
        String sku = id();
        inventory.getBean(JdbcTemplate.class).update(
                "INSERT INTO stock (sku, total, available) VALUES (?, ?, ?)", sku, units, units);
        return sku;
    }

    private static String id() {
        return UUID.randomUUID().toString();
    }
}
