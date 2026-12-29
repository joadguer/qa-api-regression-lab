package dev.portfolio;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.karatelabs.core.Runner;
import io.karatelabs.core.SuiteResult;
import org.junit.jupiter.api.Test;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Comparative wall-clock benchmark, not a throughput or load test.
 *
 * <p>Method: one discarded warm-up run (JVM class loading, JIT, Karate engine init), then
 * {@value #ITERATIONS} measured rounds that alternate which configuration runs first, so
 * neither worker count systematically benefits from a warmer JVM. Medians are reported
 * alongside every raw sample.
 */
class BenchmarkTest {
    private static final String FEATURE = "classpath:features/latency.feature";
    private static final int SEQUENTIAL_THREADS = 1;
    private static final int PARALLEL_THREADS = 4;
    private static final int ITERATIONS = Integer.getInteger("benchmark.iterations", 5);
    /** Must match the delayMs used in latency.feature. */
    private static final int SIMULATED_LATENCY_MS = 250;

    private record Measurement(long elapsedMs, int scenarioCount) {}

    @Test
    void comparesSequentialAndParallelRegressions() throws Exception {
        try (MockCommerceApi api = new MockCommerceApi()) {
            String baseUrl = api.baseUrl();

            int scenarioCount = run(baseUrl, PARALLEL_THREADS).scenarioCount(); // warm-up, discarded
            assertTrue(scenarioCount > 0, "No benchmark scenarios were selected");

            List<Long> sequential = new ArrayList<>();
            List<Long> parallel = new ArrayList<>();
            for (int i = 0; i < ITERATIONS; i++) {
                boolean sequentialFirst = i % 2 == 0;
                if (sequentialFirst) sequential.add(measure(baseUrl, SEQUENTIAL_THREADS, scenarioCount));
                parallel.add(measure(baseUrl, PARALLEL_THREADS, scenarioCount));
                if (!sequentialFirst) sequential.add(measure(baseUrl, SEQUENTIAL_THREADS, scenarioCount));
            }

            long sequentialMedian = median(sequential);
            long parallelMedian = median(parallel);
            long idealSequentialMs = (long) scenarioCount * SIMULATED_LATENCY_MS;
            long idealParallelMs = (long) Math.ceil(scenarioCount / (double) PARALLEL_THREADS) * SIMULATED_LATENCY_MS;

            var result = new LinkedHashMap<String, Object>();
            result.put("scenarioCount", scenarioCount);
            result.put("simulatedLatencyPerScenarioMs", SIMULATED_LATENCY_MS);
            result.put("sequentialThreads", SEQUENTIAL_THREADS);
            result.put("parallelThreads", PARALLEL_THREADS);
            result.put("warmupRuns", 1);
            result.put("measuredIterations", ITERATIONS);
            result.put("sequentialWallClockMsSamples", sequential);
            result.put("parallelWallClockMsSamples", parallel);
            result.put("sequentialWallClockMsMedian", sequentialMedian);
            result.put("parallelWallClockMsMedian", parallelMedian);
            result.put("medianSpeedup", round2(sequentialMedian / (double) parallelMedian));
            result.put("theoreticalMaxSpeedup", round2(idealSequentialMs / (double) idealParallelMs));
            result.put("idealSequentialMs", idealSequentialMs);
            result.put("idealParallelMs", idealParallelMs);
            result.put("javaVersion", System.getProperty("java.version"));
            result.put("availableProcessors", Runtime.getRuntime().availableProcessors());
            result.put("osName", System.getProperty("os.name"));
            result.put("note", "Local synthetic benchmark; wall clock includes runner overhead. "
                    + "Medians after one discarded warm-up run with alternating execution order.");

            Path output = Path.of("target", "benchmark", "results.json");
            Files.createDirectories(output.getParent());
            new ObjectMapper().writerWithDefaultPrettyPrinter().writeValue(output.toFile(), result);
            System.out.println("Benchmark results: " + result);
        }
    }

    private long measure(String baseUrl, int threads, int expectedScenarios) {
        Measurement m = run(baseUrl, threads);
        assertEquals(expectedScenarios, m.scenarioCount(), "Scenario count changed between runs");
        return m.elapsedMs();
    }

    private Measurement run(String baseUrl, int threads) {
        long start = System.nanoTime();
        SuiteResult result = Runner.path(FEATURE)
                .tags("@benchmark")
                .systemProperty("demo.baseUrl", baseUrl)
                // Keep benchmark output away from the functional report that CI publishes.
                .outputDir(Path.of("target", "karate-reports-benchmark"))
                .outputHtmlReport(false)
                .backupOutputDir(false)
                .outputConsoleSummary(false)
                .parallel(threads);
        long elapsedMs = (System.nanoTime() - start) / 1_000_000;
        assertTrue(result.isPassed(), "Benchmark scenario failed with " + threads + " thread(s)");
        return new Measurement(elapsedMs, result.getScenarioCount());
    }

    private static long median(List<Long> samples) {
        List<Long> sorted = samples.stream().sorted().toList();
        int n = sorted.size();
        return n % 2 == 1 ? sorted.get(n / 2) : Math.round((sorted.get(n / 2 - 1) + sorted.get(n / 2)) / 2.0);
    }

    private static double round2(double value) {
        return Math.round(value * 100.0) / 100.0;
    }
}
