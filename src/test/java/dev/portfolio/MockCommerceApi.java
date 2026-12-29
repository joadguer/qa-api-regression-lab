package dev.portfolio;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;

import java.io.IOException;
import java.math.BigDecimal;
import java.net.InetSocketAddress;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Synthetic, in-memory HTTP API for portfolio demonstrations only.
 * No real customer, payment, employer or production systems are involved.
 */
public final class MockCommerceApi implements AutoCloseable {
    private static final ObjectMapper JSON = new ObjectMapper();
    private final HttpServer server;
    private final ExecutorService executor;
    private final AtomicLong sequence = new AtomicLong(1000);
    private final Map<String, Order> orders = new ConcurrentHashMap<>();
    private final Map<String, Order> idempotentOrders = new ConcurrentHashMap<>();
    private final Object idempotencyLock = new Object();

    private record Order(String id, String sku, int quantity, BigDecimal unitPrice,
                         BigDecimal total, String status) {}

    public MockCommerceApi() throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        // HttpServer matches contexts by prefix ("/healthz" would hit "/health"), so every
        // handler checks its exact path and "/" catches anything unknown with a JSON 404.
        server.createContext("/", x -> write(x, 404, Map.of("error", "NOT_FOUND")));
        server.createContext("/health", this::health);
        server.createContext("/orders", this::orders);
        server.createContext("/slow", this::slow);
        executor = Executors.newFixedThreadPool(12);
        server.setExecutor(executor);
        server.start();
    }

    public String baseUrl() {
        return "http://127.0.0.1:" + server.getAddress().getPort();
    }

    private void health(HttpExchange x) throws IOException {
        if (!"/health".equals(x.getRequestURI().getPath())) {
            write(x, 404, Map.of("error", "NOT_FOUND")); return;
        }
        if (!"GET".equals(x.getRequestMethod())) {
            write(x, 405, Map.of("error", "METHOD_NOT_ALLOWED")); return;
        }
        write(x, 200, Map.of("status", "UP"));
    }

    private void orders(HttpExchange x) throws IOException {
        String path = x.getRequestURI().getPath();
        boolean collection = "/orders".equals(path);
        boolean item = path.matches("/orders/[^/]+");
        if (!collection && !item) {
            write(x, 404, Map.of("error", "NOT_FOUND")); return;
        }
        if ("POST".equals(x.getRequestMethod()) && collection) {
            createOrder(x); return;
        }
        if ("GET".equals(x.getRequestMethod()) && item) {
            String id = path.substring("/orders/".length());
            Order order = orders.get(id);
            if (order == null) { write(x, 404, Map.of("error", "ORDER_NOT_FOUND")); return; }
            write(x, 200, order); return;
        }
        write(x, 405, Map.of("error", "METHOD_NOT_ALLOWED"));
    }

    private void createOrder(HttpExchange x) throws IOException {
        JsonNode input;
        try {
            input = JSON.readTree(x.getRequestBody());
            if (input == null || !input.isObject()
                    || !input.hasNonNull("sku") || input.get("sku").asText().isBlank()
                    || !input.has("quantity") || !input.get("quantity").isIntegralNumber()
                    || !input.get("quantity").canConvertToInt()
                    || !input.has("unitPrice") || !input.get("unitPrice").isNumber()) {
                write(x, 400, Map.of("error", "INVALID_ORDER")); return;
            }
        } catch (Exception malformed) {
            write(x, 400, Map.of("error", "INVALID_JSON")); return;
        }

        String sku = input.get("sku").asText();
        int quantity = input.get("quantity").intValue();
        BigDecimal price = input.get("unitPrice").decimalValue();
        if (quantity <= 0 || quantity > 1000 || price.signum() < 0 || price.scale() > 2) {
            write(x, 400, Map.of("error", "INVALID_ORDER")); return;
        }
        String key = x.getRequestHeaders().getFirst("Idempotency-Key");
        // Coarse lock is intentional for this tiny deterministic fixture, not a production pattern.
        synchronized (idempotencyLock) {
            if (key != null && !key.isBlank()) {
                Order existing = idempotentOrders.get(key);
                if (existing != null) {
                    boolean same = existing.sku().equals(sku)
                            && existing.quantity() == quantity
                            && existing.unitPrice().compareTo(price) == 0;
                    if (!same) {
                        write(x, 409, Map.of("error", "IDEMPOTENCY_CONFLICT")); return;
                    }
                    write(x, 200, existing); return;
                }
            }
            String id = "ord-" + sequence.incrementAndGet();
            Order created = new Order(id, sku, quantity, price,
                    price.multiply(BigDecimal.valueOf(quantity)), "CREATED");
            orders.put(id, created);
            if (key != null && !key.isBlank()) idempotentOrders.put(key, created);
            write(x, 201, created);
        }
    }

    private void slow(HttpExchange x) throws IOException {
        if (!"/slow".equals(x.getRequestURI().getPath())) {
            write(x, 404, Map.of("error", "NOT_FOUND")); return;
        }
        if (!"GET".equals(x.getRequestMethod())) {
            write(x, 405, Map.of("error", "METHOD_NOT_ALLOWED")); return;
        }
        Map<String, String> params = new java.util.HashMap<>();
        String raw = x.getRequestURI().getRawQuery();
        if (raw != null) {
            for (String token : raw.split("&")) {
                String[] pair = token.split("=", 2);
                if (pair.length == 2) params.put(pair[0], URLDecoder.decode(pair[1], StandardCharsets.UTF_8));
            }
        }
        int delay;
        try { delay = Integer.parseInt(params.getOrDefault("delayMs", "250")); }
        catch (NumberFormatException bad) { write(x, 400, Map.of("error", "INVALID_DELAY")); return; }
        if (delay < 0 || delay > 2_000) {
            write(x, 400, Map.of("error", "INVALID_DELAY")); return;
        }
        try { Thread.sleep(delay); }
        catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            write(x, 503, Map.of("error", "INTERRUPTED")); return;
        }
        write(x, 200, Map.of("processed", true, "traceId", params.getOrDefault("traceId", "none"),
                "delayMs", delay));
    }

    private void write(HttpExchange x, int status, Object body) throws IOException {
        byte[] data = JSON.writeValueAsBytes(body);
        x.getResponseHeaders().set("Content-Type", "application/json; charset=utf-8");
        x.sendResponseHeaders(status, data.length);
        try (var out = x.getResponseBody()) { out.write(data); }
    }

    @Override public void close() {
        server.stop(0);
        executor.shutdownNow();
    }
}
