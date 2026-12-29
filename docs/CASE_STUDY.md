# Case Study: A Faster, Safer API Regression Feedback Loop

**Audience:** CTOs, Engineering Managers, SDET hiring teams, and SaaS founders.

## 1. Problem

As backend services grow, regression suites can become slow and expensive to maintain. Slowness often comes from a combination of unnecessary waits, shared mutable test data, redundant setup, external dependencies and sequential execution. Changing worker count without addressing isolation introduces flaky tests.

## 2. Goal

For a **synthetic commerce API**, build representative API coverage, then compare sequential execution with controlled parallel execution. Capture objective wall-clock measurements without making a claim about production performance.

## 3. Scope & technology

- Java 21 local HTTP fixture with a dynamic port
- Karate feature files for health, create/read and negative cases
- Order idempotency scenarios that check retry semantics
- JUnit 5 runners executing Karate
- GitHub Actions CI and published report artifacts
- 12 synthetic slow scenarios (250 ms per request), compared with 1 vs 4 workers

## 4. Test approach

| Category | Question | Expected assertion |
|---|---|---|
| Health | Does the service respond correctly? | `GET /health` → `200` / `status=UP` |
| Workflow | Can an order be created and fetched? | `POST /orders` → `201`, `GET /orders/{id}` → `200` |
| Calculation | Are totals computed correctly? | quantity × unitPrice = total |
| Idempotency | Does retrying the same request duplicate the order? | Same key/body → `200` and same ID |
| Conflict | Is a reused key with a different body rejected? | `409` |
| Contract | Do order responses keep their shape? | Schema match on every field |
| Validation | Are invalid quantities, prices, fields and bodies rejected? | `400` (`INVALID_ORDER` / `INVALID_JSON`) |
| Boundaries | Are the valid edges accepted? | quantity `1` and `1000` → `201` |
| Methods | Are unsupported verbs rejected? | `405` |
| Precision | Is money computed without floating-point drift? | `0.1 × 3 = 0.3`, `19.99 × 3 = 59.97` (data-driven from JSON) |
| Uniqueness | Does each new order get its own ID? | Two creates → two IDs; no key → no deduplication |
| Routing | Do unknown paths leak into known handlers? | `/healthz`, `/orders/{id}/items` → `404 NOT_FOUND` |
| Concurrency | Do simultaneous duplicate submissions create one order? | 1 × `201`, 9 × `200`, one ID — repeated 10× to expose flakiness |
| Concurrency | Do simultaneous distinct keys collide? | 10 × `201`, 10 distinct IDs |
| Lookup | How are unknown resources handled? | `404` |
| Isolation | Can parallel scenarios run independently? | All 12 request-specific trace IDs match |

### A defect found by testing

While writing the routing tests I found a real defect in the fixture: the JDK `HttpServer` matches contexts **by prefix**, so `GET /healthz` answered `200 {"status":"UP"}` and `GET /orders/ord-1/items` was handled as an order lookup. A monitoring probe pointed at the wrong path would have reported a healthy service. The fix routes on exact paths and adds a JSON `404 NOT_FOUND` fallback; the scenario outline in `health.feature` keeps it from coming back.

### Do the tests actually catch bugs? (manual mutation check)

A passing suite only matters if it fails when the code is wrong. I injected two defects into `MockCommerceApi` and re-ran the suite:

| Injected defect | Result |
|---|---|
| Compute `total` with `double` instead of `BigDecimal` | ❌ `total is calculated with exact decimal arithmetic` fails (`0.30000000000000004 ≠ 0.3`) |
| Remove the exact-path check on `/health` | ❌ 2 routing scenarios fail |

Both mutants were killed (3 of 42 scenarios failed), then the original code was restored.

## 5. Optimization hypothesis

The synthetic latency scenarios have no inter-test dependencies; running them with four workers should reduce wall-clock execution relative to a single worker when parallelism overhead is sufficiently small.

This is a **hypothesis** to measure, not a prewritten achievement.

## 6. Reproducible measurement

Run `mvn -Dtest=BenchmarkTest test` on the same environment. The test does one discarded warm-up run, then alternates 1-worker and 4-worker runs over 5 iterations, and saves `target/benchmark/results.json` with every raw sample, the medians, the median speedup and the theoretical maximum. Timing includes runner overhead; the warm-up and alternating order stop JVM start-up cost from inflating the speedup above the theoretical 4×.

Observed results (raw samples are in `target/benchmark/results.json`):

| Environment | Runs | Median sequential (ms) | Median parallel (ms) | Median speedup |
|---|---:|---:|---:|---:|
| Local JDK 21.0.13 / Intel i7-13700H, 20 logical CPUs, Linux | 5 (+1 warm-up) | 3,094 | 781 | 3.96× |
| GitHub Actions / ubuntu-latest | 5 (+1 warm-up) | see the `benchmark` job summary | | |

The theoretical delay only is 3,000 ms sequential vs. 750 ms with four workers, assuming ideal scheduling. **These are not measured results.**

## 7. What I would improve next

- Version the order schema and add backward-compatibility checks between versions.
- Introduce service virtualization for third-party dependencies and transient errors.
- Validate timeouts and retry behavior against injected transient failures.
- Add historical CI timing trends and flaky-test tracking across runs.
- Automate the mutation check with a tool such as PIT instead of doing it by hand.
- Run performance experiments with an actual load-testing tool when throughput or latency under load is the target.

## 8. Why a customer or hiring manager should care

The value is the **method**: capture a baseline, isolate scenarios, optimize the longest bottlenecks, keep assertions strict and report results transparently. This repo shows the method on a harmless local example. It does not claim to reproduce an employer's production system or internal improvements.

## 9. Interview narrative (60–90 seconds)

> I built a self-contained API automation lab using Java, Karate and JUnit. The project validates end-to-end order flows, idempotent retries, exact money arithmetic, race conditions and negative scenarios against a synthetic local API. Writing the routing tests exposed a real prefix-matching defect, which I fixed and locked in with a regression test, and I verified the suite by injecting bugs and confirming it fails. I separated independent scenarios from stateful workflows, then measured the same 12 requests with one and four execution workers. I save the raw results as CI artifacts rather than claiming an unverified speedup. This demonstrates how I approach reliable API coverage and regression feedback time, and it is separate from my confidential professional projects.
