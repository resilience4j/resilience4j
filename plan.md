---
name: Retry jitter strategies
overview: Retry already has one optional symmetric jitter, and the default wait is still a fixed duration. Add a configurable jitter layer with several strategies, a client-supplied jitterMs that is always salted, and per-call state so different downstreams do not collapse onto the same millisecond wait.
todos:
  - id: jitter-core
    content: Add JitterStrategy, JitterConfig, and a seedable jitter calculator in resilience4j-core, covering randomized, full, and decorrelated waits, a salted client jitterMs, plus min-spread and non-zero floor.
    status: completed
  - id: retry-context
    content: Apply the jitter inside RetryImpl sync and async contexts using per-call RNG and previous-sleep state, and expose jitter strategy and jitterMs on RetryConfig.Builder.
    status: completed
  - id: config-mapping
    content: Map jitterStrategy, jitterMs, and jitterMinSpread in CommonRetryConfigurationProperties and commons-configuration, rejecting null, non-positive, non-numeric, and out-of-range jitterMs. Keep enableRandomizedWait as the symmetric strategy.
    status: completed
  - id: tests
    content: Add deterministic unit tests for strategy bounds, salted jitterMs, cross-name phase separation, decorrelated divergence, and property mapping.
    status: completed
isProject: false
---

# Configurable retry jitter

## What exists today

Retry does have jitter, but only as an opt-in, and only as one shape. The default is still a fixed wait.

- [`RetryConfig.waitDuration`](resilience4j-retry/src/main/java/io/github/resilience4j/retry/RetryConfig.java) installs a constant interval (`attempt -> waitDuration`). `RetryConfig.ofDefaults()` waits 500ms every time.
- [`IntervalFunction`](resilience4j-core/src/main/java/io/github/resilience4j/core/IntervalFunction.java) already offers two randomized factories, both using the same formula in `IntervalFunctionCompanion.randomize`:
  - `ofRandomized(interval, factor)` — symmetric band around a fixed base, default factor `0.5`, range `[base*(1-factor), base*(1+factor)]`.
  - `ofExponentialRandomBackoff(...)` — same band around an exponential base.
- Spring, Micronaut, and commons-configuration already map this through [`CommonRetryConfigurationProperties.configureRetryIntervalFunction`](resilience4j-framework-common/src/main/java/io/github/resilience4j/common/retry/configuration/CommonRetryConfigurationProperties.java): `enableRandomizedWait` plus optional `randomizedWaitFactor`, combined with `enableExponentialBackoff`. If neither flag is set, the builder calls `waitDuration` and every attempt waits the same duration.
- [`RetryImpl`](resilience4j-retry/src/main/java/io/github/resilience4j/retry/internal/RetryImpl.java) sleeps (or returns, for async) whatever `IntervalBiFunction` returns. Reactor, RxJava, and the Spring aspects all use that same value, so a change inside the retry context reaches every adapter.

That is not enough for the two cases you called out.

**Only one strategy.** There is no full jitter and no decorrelated jitter. Exponential backoff with randomization left off is a pure function of the attempt number, so every downstream that shares the config waits the exact same time.

**Same or zero waits still happen when randomization is on.**

- Every instance samples the same narrow distribution. `randomize` uses the JVM-wide `Math.random()` and then truncates to milliseconds. A short `waitDuration` and a small factor collapse onto a handful of integer buckets. Example: 10ms with factor `0.1` is only about 9–11ms.
- `Math.max(1.0, randomizedValue)` turns a near-zero draw into exactly 1ms for every caller.
- The interval function is shared and stateless aside from that global RNG. Decorrelated jitter (next wait depends on the previous actual wait) cannot live on it: one `Retry` instance is used by many concurrent calls. Previous-wait state has to sit on `ContextImpl` and `AsyncContextImpl`.
- A shared RNG also does not separate downstreams. Two retries named `payment` and `inventory`, created from the same config and failing together, draw from the same band.

Circuit breaker open-state waits use the same `randomize` helper. Leave that formula alone so this work does not change circuit breaker behavior.

## Approach

Keep the base schedule as it is (fixed `waitDuration` or exponential). Add a separate jitter layer that runs inside the retry context after `intervalBiFunction` returns the base. Default strategy is `NONE`, so existing configs keep today's waits.

```mermaid
flowchart LR
  base["Base interval: fixed or exponential"]
  strategy["Jitter strategy"]
  clientMs["Client jitterMs"]
  salt["Per-call salt and name phase"]
  sleep["sleep or async timer"]
  base --> strategy --> salt
  clientMs --> salt
  salt --> sleep
```

### Strategies

Put a `JitterStrategy` enum and a small `Jitter` calculator in `resilience4j-core` (next to `IntervalFunction`), and a `JitterConfig` on `RetryConfig`.

- `NONE` — return the base unchanged. Default.
- `RANDOMIZED` — today's symmetric band, so `enableRandomizedWait` stays compatible. Factor in `[0, 1]`, default `0.5`.
- `FULL` — AWS full jitter: uniform draw in `[1, cap]`, where `cap` is the base interval (already capped by `exponentialMaxWaitDuration` when exponential backoff is on).
- `DECORRELATED` — AWS decorrelated jitter: `min(cap, randomBetween(base, previousSleep * 3))`. `previousSleep` starts at the base and is stored on that call's context, not on the shared config.

`FULL` and `DECORRELATED` are the ones that actually spread a herd. `RANDOMIZED` stays so current properties do not change meaning.

### Client `jitterMs`

Callers can pass a jitter budget in milliseconds. The library must not add that number as a fixed offset. Two downstreams that both configure `jitterMs: 50` would otherwise wait the same extra 50ms and line up again.

`jitterMs` is optional only when the setting is absent. Leaving the property unset skips this extra term. An explicit value is validated before the config is built, and an invalid value fails configuration rather than being coerced into a wait.

### `jitterMs` validation

Checked in `RetryConfig.Builder.jitterMs`, in `CommonRetryConfigurationProperties.InstanceProperties.setJitterMs`, and again when commons-configuration parses the key. All three reject with `IllegalArgumentException` (commons-configuration wraps that in its existing `ConfigParseException`). The message names `jitterMs` and the rejected value.

| Input | Result |
| --- | --- |
| Key or builder call omitted | Feature off. No extra term. |
| `null` passed to the builder or setter, YAML `jitterMs: null`, or a blank commons-configuration value (`""`, whitespace) | Reject. Null is not treated as "off", so a typo cannot silently disable jitter. |
| Negative (`-1` and below) | Reject. |
| `0` | Reject. There is no positive budget to draw from, so salt cannot spread callers. Use an unset property to turn the feature off. |
| Non-integer (`1.5`, `50ms`, `true`, a list, `foo`) | Reject. The unit is whole milliseconds. Do not truncate or parse a `Duration` string. |
| Greater than `Integer.MAX_VALUE - saltSpan` | Reject. `SplittableRandom.nextInt` needs a positive int bound, and `jitterMs + saltSpan` must not overflow. `saltSpan` is known at build time from `jitterMinSpread` (default 20ms). |

The builder method takes `Long`, not a primitive, so a null argument is visible and rejected. A `long` overload may delegate to it for callers who already have a primitive. Range checks run in one shared helper used by the builder and both configuration modules, so the rules cannot drift.

At wait time, if `base + extra` would overflow a `long`, clamp to `Long.MAX_VALUE - phase` instead of throwing from inside the retry or pinning every caller to `Long.MAX_VALUE`. That case only happens when the base interval itself is already near the top of the range.

When it is set and positive, the added wait is:

```text
draw  = uniform(0, jitterMs)          // per-call SplittableRandom, not the raw jitterMs
phase = 1 + floorMod(nameHash ^ contextSeed, saltSpan)
extra = min(jitterMs + saltSpan, draw + phase)
```

`saltSpan` is at least 1ms and at most `min(jitterMs, jitterMinSpread)`. `phase` is always applied, including when `draw` is 0 and when two callers draw the same number. The same `jitterMs` therefore does not produce the same extra wait. `extra` stays in `[1, jitterMs + saltSpan]`, so the client budget is the scale and the salt can extend it by at most `saltSpan` instead of being clipped back to a shared bucket.

This term is independent of the strategy:

- Strategy `NONE` and `jitterMs: 50` means `wait = base + salted(50)`. That is the simple client API on top of today's fixed `waitDuration`.
- Strategy `FULL` (or any other) and `jitterMs` both set means the strategy runs on the base first, then this salted extra is added. `jitterMs` is not ignored and does not replace the strategy.

### Avoiding 0 and identical waits

Apply the jitter in both context types in [`RetryImpl`](resilience4j-retry/src/main/java/io/github/resilience4j/retry/internal/RetryImpl.java), in the methods that already call `intervalBiFunction` (`waitIntervalAfterException`, `waitIntervalAfterRuntimeException`, `AsyncContextImpl.onError`, `AsyncContextImpl.onResult`). The event (`RetryOnRetryEvent`) then records the wait that is actually used. RxJava and Reactor timers follow that value with no adapter changes.

Per call context:

- Own `SplittableRandom`, seeded with `retryName` mixed with a random long from `ThreadLocalRandom`. Do not use `Math.random()`. Two downstreams with different names do not share a sequence. Two pods with the same name still differ because each context mixes in a fresh random seed. Two concurrent calls on one `Retry` each have their own context and seed.
- `AtomicLong previousSleep` for `DECORRELATED`, updated only on that context.

Floor and spread rules, used by every strategy except `NONE`:

- Never return `0`. A draw below 1ms becomes `1 + phase`, where `phase = floorMod(nameHash, minSpreadMillis)`, then clamp to the configured max wait. Identical "almost zero" results become different small waits for different retry names.
- `jitterMinSpread` (default something small and explicit, proposed `20ms`): if the strategy's window is narrower than this, widen it up to `minSpread`, still capped by max wait. This is what stops a 10ms base with a tiny factor from landing every downstream on the same millisecond.
- Same-name callers that draw the same first value still diverge on the next attempt when the strategy is `DECORRELATED`, because the next draw is based on the previous actual sleep.

This reduces collisions. It cannot make them impossible when many callers share a short cap.

### Configuration

Programmatic, on [`RetryConfig.Builder`](resilience4j-retry/src/main/java/io/github/resilience4j/retry/RetryConfig.java):

```java
RetryConfig.custom()
    .waitDuration(Duration.ofMillis(200))
    .jitterMs(50)
    .jitter(JitterConfig.of(JitterStrategy.FULL).minSpread(Duration.ofMillis(20)))
    .build();
```

`jitterMs` can be set on its own. The strategy builder stays optional.

Exponential backoff stays a separate choice, as it is today. The strategy wraps whatever base the interval function produced, and `jitterMs` is salted and added after that.

Properties, on `CommonRetryConfigurationProperties.InstanceProperties`, which already feeds Spring 6, Spring Boot 3, Spring Boot 4, and Micronaut:

- `jitterMs`: optional only when omitted. When present, a whole number of milliseconds in `[1, Integer.MAX_VALUE - saltSpan]`, validated as above, then always salted.
- `jitterStrategy`: `none` (default) | `randomized` | `full` | `decorrelated`
- `jitterMinSpread`: duration, optional
- Existing `randomizedWaitFactor` applies to `randomized`. Existing `enableRandomizedWait: true` with no `jitterStrategy` keeps mapping to `RANDOMIZED`, so current YAML does not change behavior.
- When `jitterStrategy` is set, it wins over the boolean flag.
- `jitterMs` composes with whichever strategy is selected. It does not turn the strategy off.

Also read the new keys in [`CommonsConfigurationRetryConfiguration`](resilience4j-commons-configuration/src/main/java/io/github/resilience4j/commons/configuration/retry/configure/CommonsConfigurationRetryConfiguration.java).

Do not change [`IntervalFunction.randomize`](resilience4j-core/src/main/java/io/github/resilience4j/core/IntervalFunction.java). Circuit breaker open-state backoff uses it. New retry jitter should call the new calculator, not that helper.

## Tests

Inject the random source into the calculator so tests are deterministic.

- Each strategy: bounds, cap, and "not zero".
- `jitterMs` alone: result is `base + extra` with `extra` in `[1, jitterMs + saltSpan]`, and the raw `jitterMs` is not added as a constant.
- Two contexts, same `jitterMs`, same forced draw, different retry names: extras differ by the name phase.
- `jitterMs` plus a strategy: strategy output and the salted extra both show up in the final wait.
- A missing `jitterMs` leaves the wait unchanged aside from any strategy.
- Explicit `null`, blank string, `0`, negative, fractional, non-numeric, and above-range `jitterMs` values are rejected on the builder, on the Spring property setter, and in commons-configuration.
- `RANDOMIZED` matches today's band for a fixed seed, so the old property path is still the symmetric formula.
- Two contexts, different retry names, same seed and a base that would have floored to 1ms: waits differ by the name phase.
- `DECORRELATED`: same first draw, second waits diverge.
- Window narrower than `jitterMinSpread` is widened.
- `CommonRetryConfigurationProperties` mapping: default stays fixed; `enableRandomizedWait` still selects symmetric jitter; `jitterStrategy: full` selects full jitter.
- One `RetryImpl` test that a configured jitter changes the slept interval (the existing `sleepFunction` hook can capture it).

## Out of scope

- Changing the default of 500ms fixed wait. Jitter stays opt-in.
- Circuit breaker, rate limiter, and hedge waits.
- Kotlin wrappers. They call the Java `RetryConfig` builder, so they pick this up without a new DSL. Confirm that while implementing; add a helper only if the Kotlin builder hides `jitter`.
