package com.flashorder.inventory;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.web.client.RestClient;
import tools.jackson.databind.JsonNode;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        args = "--spring.config.name=inventory")
@EnabledIfEnvironmentVariable(named = "INVENTORY_DB_URL", matches = ".+")
class InventoryHttpTest {
    @LocalServerPort
    private int port;
    @Autowired
    private JdbcTemplate jdbc;
    private RestClient client;

    @BeforeEach
    void createClient() {
        client = RestClient.create("http://127.0.0.1:" + port);
    }

    @Test
    void sameOrderReservesOnlyOnce() {
        String sku = seed(2);
        String orderId = id();

        JsonNode first = reserve(orderId, sku);
        assertThat(first.path("status").asString()).isEqualTo("RESERVED");
        assertThat(reserve(orderId, sku)).isEqualTo(first);
        assertThat(stock(sku).path("available").asInt()).isEqualTo(1);
        assertThat(stock(sku).path("reserved").asInt()).isEqualTo(1);
    }

    @Test
    void twoOrdersRaceForTheLastUnit() throws Exception {
        assertLimitedStock(1, 2);
    }

    @Test
    void oneHundredUnitsDoNotOversellUnderConcurrentRequests() throws Exception {
        assertLimitedStock(100, 240);
    }

    @Test
    void concurrentRetriesForOneOrderShareTheSameReservation() throws Exception {
        String sku = seed(20);
        String orderId = id();
        List<JsonNode> replies = concurrently(16, () -> reserve(orderId, sku));
        assertThat(replies).allMatch(response -> response.equals(replies.getFirst()));
        assertThat(replies.getFirst().path("status").asString()).isEqualTo("RESERVED");
        assertThat(stock(sku).path("reserved").asInt()).isEqualTo(1);
    }

    private void assertLimitedStock(int units, int requests) throws Exception {
        String sku = seed(units);
        List<JsonNode> replies = concurrently(requests, () -> reserve(id(), sku));
        List<String> statuses = replies.stream().map(reply -> reply.path("status").asString()).toList();
        assertThat(statuses.stream().filter("RESERVED"::equals).count()).isEqualTo(units);
        assertThat(statuses.stream().filter("SOLD_OUT"::equals).count()).isEqualTo(requests - units);
        JsonNode stock = stock(sku);
        assertThat(stock.path("available").asInt()).isZero();
        assertThat(stock.path("reserved").asInt()).isEqualTo(units);
    }

    private List<JsonNode> concurrently(int requests, Callable<JsonNode> request) throws Exception {
        try (var pool = Executors.newFixedThreadPool(Math.min(32, requests))) {
            CountDownLatch start = new CountDownLatch(1);
            List<Future<JsonNode>> futures = new ArrayList<>();
            for (int i = 0; i < requests; i++) {
                futures.add(pool.submit(() -> {
                    start.await();
                    return request.call();
                }));
            }
            start.countDown();
            List<JsonNode> replies = new ArrayList<>();
            for (Future<JsonNode> future : futures) {
                replies.add(future.get(15, TimeUnit.SECONDS));
            }
            return replies;
        }
    }

    private JsonNode reserve(String orderId, String sku) {
        return client.put().uri("/inventory/reservations/{id}", orderId)
                .contentType(MediaType.APPLICATION_JSON)
                .body(Map.of("sku", sku, "quantity", 1))
                .retrieve().body(JsonNode.class);
    }

    private JsonNode stock(String sku) {
        return client.get().uri("/inventory/stock/{sku}", sku).retrieve().body(JsonNode.class);
    }

    private String seed(int quantity) {
        String sku = id();
        jdbc.update("INSERT INTO stock (sku, total, available) VALUES (?, ?, ?)", sku, quantity, quantity);
        return sku;
    }

    private String id() {
        return UUID.randomUUID().toString();
    }
}
