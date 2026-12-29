package dev.portfolio;

import io.karatelabs.core.Runner;
import io.karatelabs.core.SuiteResult;
import org.junit.jupiter.api.Test;

import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Runs every functional Karate feature in parallel against a fresh {@link MockCommerceApi}.
 *
 * <p>Select a subset with tags, e.g. {@code mvn test -Dtest=RegressionTest -Dkarate.tags=@smoke}
 * or {@code -Dkarate.tags=@negative}. The benchmark scenarios are always excluded here.
 */
class RegressionTest {
    private static final int THREADS = 4;

    @Test
    void validatesCommerceApi() throws Exception {
        String tags = System.getProperty("karate.tags", "").trim();
        try (MockCommerceApi api = new MockCommerceApi()) {
            Runner.Builder runner = Runner.path("classpath:features")
                    // Scoped to this run instead of a JVM-wide System property.
                    .systemProperty("demo.baseUrl", api.baseUrl())
                    .outputDir(Path.of("target", "karate-reports"))
                    .outputHtmlReport(true)
                    .outputJunitXml(true) // one <testcase> per scenario, consumed by CI
                    .backupOutputDir(false);
            runner = tags.isEmpty() ? runner.tags("~@benchmark") : runner.tags(tags, "~@benchmark");
            SuiteResult results = runner.parallel(THREADS);

            assertTrue(results.getScenarioCount() > 0, "No scenarios matched tags: " + tags);
            assertTrue(results.isPassed(), results.getScenarioFailedCount() + " of "
                    + results.getScenarioCount() + " scenarios failed: " + results.getErrors()
                    + " (see target/karate-reports/index.html)");
        }
    }
}
