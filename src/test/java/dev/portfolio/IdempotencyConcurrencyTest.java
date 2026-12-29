package dev.portfolio;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.RepeatedTest;
import org.junit.jupiter.api.Test;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.IntFunction;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * Race-condition tests for order creation. Plain Java because Karate scenarios cannot easily
 * release N requests at the same instant: a {@link CountDownLatch} holds every request until
 * all are ready. The race test is repeated so an intermittent double-create would surface as
 * a failure instead of a lucky pass.
 */
class IdempotencyConcurrencyTest {
    private static final ObjectMapper JSON = new ObjectMapper();
    private static final int CONCURRENT_REQUESTS = 10;
    private static final String BODY = "{\"sku\":\"RACE-1\",\"quantity\":3,\"unitPrice\":4.50}";

    private MockCommerceApi api;
    private HttpClient client;
    private ExecutorService pool;

    @BeforeEach
    void start() throws Exception {
        api = new MockCommerceApi();
        client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build();
        pool = Executors.newFixedThreadPool(CONCURRENT_REQUESTS);
    }

    @AfterEach
    void stop() {
        pool.shutdownNow();
        client.close();
        api.close();
    }

    @RepeatedTest(value = 10, name = "{displayName} [{currentRepetition}/{totalRepetitions}]")
    void simultaneousDuplicateSubmissionsCreateExactlyOneOrder() {
        List<HttpResponse<String>> responses = fireSimultaneously(i -> "concurrent-demo-key");

        long created = responses.stream().filter(r -> r.statusCode() == 201).count();
        long replayed = responses.stream().filter(r -> r.statusCode() == 200).count();
        Set<String> ids = responses.stream().map(r -> readId(r.body())).collect(Collectors.toSet());

        assertEquals(1, created, "Exactly one request should create the order");
        assertEquals(CONCURRENT_REQUESTS - 1, replayed, "All other requests should replay it");
        assertEquals(1, ids.size(), "Every response should reference the same order: " + ids);
    }

    @Test
    void simultaneousSubmissionsWithDistinctKeysCreateDistinctOrders() {
        List<HttpResponse<String>> responses = fireSimultaneously(i -> "distinct-key-" + i);

        Set<String> ids = responses.stream().map(r -> readId(r.body())).collect(Collectors.toSet());
        assertEquals(CONCURRENT_REQUESTS, responses.stream().filter(r -> r.statusCode() == 201).count(),
                "Every distinct key should create its own order");
        assertEquals(CONCURRENT_REQUESTS, ids.size(), "Order IDs must never collide: " + ids);
    }

    private List<HttpResponse<String>> fireSimultaneously(IntFunction<String> keyForRequest) {
        CountDownLatch startGate = new CountDownLatch(1);
        List<CompletableFuture<HttpResponse<String>>> futures = new ArrayList<>();
        for (int i = 0; i < CONCURRENT_REQUESTS; i++) {
            HttpRequest request = HttpRequest.newBuilder(URI.create(api.baseUrl() + "/orders"))
                    .timeout(Duration.ofSeconds(5))
                    .header("Content-Type", "application/json")
                    .header("Idempotency-Key", keyForRequest.apply(i))
                    .POST(HttpRequest.BodyPublishers.ofString(BODY))
                    .build();
            futures.add(CompletableFuture.supplyAsync(() -> {
                try {
                    startGate.await();
                    return client.send(request, HttpResponse.BodyHandlers.ofString());
                } catch (Exception e) {
                    throw new RuntimeException(e);
                }
            }, pool));
        }
        startGate.countDown();
        return futures.stream().map(CompletableFuture::join).toList();
    }

    private static String readId(String body) {
        try {
            JsonNode node = JSON.readTree(body);
            return node.path("id").asText("<missing>");
        } catch (Exception e) {
            return "<unparseable: " + body + ">";
        }
    }
}
