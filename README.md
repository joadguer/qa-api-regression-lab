# API Regression Acceleration Lab

[![API regression and benchmark](https://github.com/joadguer/qa-api-regression-lab/actions/workflows/ci.yml/badge.svg)](https://github.com/joadguer/qa-api-regression-lab/actions/workflows/ci.yml)
![Java 21](https://img.shields.io/badge/Java-21-informational)
![Karate 2](https://img.shields.io/badge/Karate-2.1-informational)
![JUnit 5](https://img.shields.io/badge/JUnit-5-informational)
![License: MIT](https://img.shields.io/badge/license-MIT-green)

A self-contained API test automation project: **53 automated tests** (42 Karate scenarios and 11 JUnit concurrency runs) against an in-memory commerce API, a CI pipeline that reports every scenario, and a reproducible benchmark that measured a **3.96× faster regression run** with 4 parallel workers (theoretical max 4×).

Clone it and run `./mvnw test`. No database, Docker, API key or Maven install is needed.

> **Independence & disclosure:** this is an original demonstration built for my personal portfolio. It uses no code, endpoints, data, architecture or metrics from any employer or client, and its results must not be presented as results from prior employment.

## What this project shows about how I test

| Skill | Where to see it |
|---|---|
| **End-to-end API workflows**: create, capture the ID, retrieve, verify | `orders.feature`: *create order then retrieve it* |
| **Contract testing** with a schema shared by every scenario | `schemas/order.json`, used by `orders.feature` and the helper |
| **Reusable test code**: a callable step, not copy-paste | `helpers/create-order.feature`, called with `call createOrder {...}` |
| **Data-driven testing** from an external JSON file | `data/pricing-cases.json` → *total is calculated with exact decimal arithmetic* |
| **Negative and boundary testing**: 29 scenarios | invalid, fractional or string quantities; missing or blank fields; over-precise prices; malformed JSON; wrong verbs; edges `1` / `1000` |
| **Money-correctness thinking**: catching floating-point drift | `0.1 × 3` must equal `0.3`, not `0.30000000000000004` |
| **Concurrency / race-condition testing** | `IdempotencyConcurrencyTest`: a latch releases 10 requests at once, repeated 10× to expose flakiness |
| **Finding and fixing a real defect**, then preventing it from coming back | prefix routing bug: `/healthz` answered `200 UP` → fixed + regression outline in `health.feature` |
| **Verifying that tests can actually fail** | manual mutation check: 2 injected bugs, both caught ([case study](docs/CASE_STUDY.md#do-the-tests-actually-catch-bugs-manual-mutation-check)) |
| **Test selection by tags**: smoke, regression, negative | `-Dkarate.tags=@smoke`; CI runs smoke first and fails fast |
| **Parallel execution and honest benchmarking** | `BenchmarkTest`: warm-up, alternating order, medians and raw samples in JSON |
| **CI/CD**: per-scenario reporting and artifacts | `.github/workflows/ci.yml` + `scripts/ci_summary.py` (job summary table) |

## Test inventory

| Area | Scenarios | Examples of what is asserted |
|---|---:|---|
| Health & routing | 6 | `GET /health` contract; unknown routes → JSON `404` |
| Order workflow & contract | 3 | create → get by ID; unique IDs; unknown ID → `404`; schema on every response |
| Idempotency | 3 | same key + body → same order (`200`); same key, different body → `409`; no key → never deduplicated |
| Pricing (data-driven) | 6 | exact decimal totals, zero price, large prices |
| Validation & boundaries | 17 | quantities `0`, `-1`, `1001`, `2.5`, `'3'`, `null`; missing/blank/typed fields; arrays; malformed JSON; edges `1`, `1000` |
| HTTP semantics | 7 | `405` for unsupported verbs; `400` for invalid delay values |
| Concurrency (JUnit) | 11 | 10 simultaneous duplicates → exactly 1 order (×10 runs); 10 distinct keys → 10 distinct IDs |
| Benchmark (opt-in) | 12 | independent `/slow` requests, 1 worker vs. 4 |

## Quick start

Prerequisite: **JDK 21+**. The Maven Wrapper downloads Maven on the first run.

```bash
./mvnw test                                            # full functional + concurrency suite (~5 s)
./mvnw test -Dtest=RegressionTest -Dkarate.tags=@smoke     # smoke only
./mvnw test -Dtest=RegressionTest -Dkarate.tags=@negative  # negative cases only
./mvnw test -Pbenchmark                                # everything + the timing benchmark
./mvnw test -Dtest=BenchmarkTest -Dbenchmark.iterations=9  # more benchmark samples
python3 scripts/ci_summary.py                          # Markdown summary of the last run
```

| Output | Location |
|---|---|
| Karate HTML report (each step, request and response) | `target/karate-reports/index.html` |
| JUnit XML, one `<testcase>` per scenario | `target/karate-reports/junit-xml/` |
| Surefire reports | `target/surefire-reports/` |
| Benchmark raw samples and medians | `target/benchmark/results.json` |

## Architecture

```text
RegressionTest (JUnit 5) ── starts ──> MockCommerceApi (127.0.0.1:random_port)
          │                                         │
          └── Karate, 4 threads ────── HTTP ────────┤
                 features/health.feature            │
                 features/orders.feature            │
                   ├── schemas/order.json           │
                   ├── helpers/create-order.feature │
                   └── data/pricing-cases.json      │
                                                    │
IdempotencyConcurrencyTest ── 10 concurrent POSTs ──┤
                                                    │
BenchmarkTest ── latency.feature, 1 vs 4 workers ───┘
                       └──> target/benchmark/results.json
```

Each test class starts its own fixture on an ephemeral port, so runs never collide and nothing outside `localhost` is contacted.

## A defect this suite found

The JDK `HttpServer` matches contexts **by prefix**. Before the fix, `GET /healthz` returned `200 {"status":"UP"}` and `GET /orders/ord-1/items` was treated as an order lookup. A health probe pointed at the wrong URL would have reported a healthy service. The fixture now routes on exact paths with a JSON `404 NOT_FOUND` fallback, and a scenario outline in `health.feature` keeps it fixed.

## Benchmark: measured, not assumed

The benchmark runs **12 independent** requests to `/slow`, each with a synthetic 250 ms delay, with **1** Karate worker and then with **4**. The theoretical lower bounds are 3,000 ms and 750 ms.

**Method:** one discarded warm-up run (class loading, JIT, Karate start-up), then 5 measured rounds that alternate which configuration goes first. `results.json` records every raw sample, the medians and the Java/CPU/OS environment. Without the warm-up, start-up cost lands on the sequential run and inflates the speedup above the theoretical 4×. That would be a measurement artifact, not a real gain.

| Environment | Median, 1 worker | Median, 4 workers | Speedup |
|---|---:|---:|---:|
| Intel i7-13700H (20 logical CPUs), Java 21.0.13, Linux | 3,094 ms | 781 ms | **3.96×** |

The test asserts **correctness**, not a fixed speedup, so slow CI runners cannot make it flaky. The workload is synthetic: the result shows that isolated scenarios parallelize well. It is not a claim about any production system. The CI `benchmark` job publishes its own numbers in the job summary.

## Engineering decisions and tradeoffs

- **State isolation:** every scenario creates its own data and captures its own IDs, and benchmark scenarios are read-only with unique trace IDs. That is what makes 4-thread execution safe.
- **Shared schema and helpers:** a contract change is made in one file, not in every scenario.
- **Exact decimals:** prices are validated to 2 decimal places and totals use `BigDecimal`. A data-driven outline locks this in.
- **Karate + plain Java:** Karate covers HTTP behaviour readably; JUnit and a `CountDownLatch` cover the true simultaneity that Karate cannot express.
- **Benchmark opt-in:** `./mvnw test` stays fast. Timing runs in its own profile and in its own CI job.
- **Scope:** this is a test-engineering demonstration, not a production commerce service or a load-testing tool. Real idempotency also needs persistence, expiry and failure handling.

## Project structure

```text
src/test/java/dev/portfolio/
  MockCommerceApi.java             # Synthetic HTTP fixture (exact routing, BigDecimal pricing)
  RegressionTest.java              # Karate runner: 4 threads, tag filter, JUnit XML
  IdempotencyConcurrencyTest.java  # Latch-released concurrent requests, repeated runs
  BenchmarkTest.java               # Warm-up + alternating 1 vs 4 worker runs, medians
src/test/resources/
  karate-config.js                 # Base URL injected by the runner, timeouts
  features/   health.feature · orders.feature · latency.feature
  helpers/    create-order.feature (@ignore, called from scenarios)
  schemas/    order.json
  data/       pricing-cases.json
scripts/      ci_summary.py · summarize_benchmark.py
.github/workflows/ci.yml           # smoke → full suite → summary; separate benchmark job
docs/         CASE_STUDY.md · LINKEDIN_POST.md · PUBLISHING_CHECKLIST.md
```

## About this project

I built this lab to show how I approach API quality engineering: tests that cover the failure modes, not only the happy path; scenarios independent enough to run in parallel; a suite that I verify can fail; and measurements reported with their method and limits. My professional work stays separate from this public repository and respects confidentiality obligations.

For the full narrative, see the [case study](docs/CASE_STUDY.md).

## License

MIT — see [LICENSE](LICENSE).
