# Codebase overview
_Exported on 14/12/2026 at 15:18:29 GMT+5:30 from Grok Build (3.34.14)_

---

**User**

Help me understand the codebase.
Create a markdown file in the following format:

* What does the codebase do
* Main modules
*How do modules interact with each other
* Flow diagram (mermaid) that shows how each module interact with each other
* Steps to run this locally
* Are there unit tests for each module


If you arent sure about something, be clear about it.

---

**Grok Build**

I'll start by mapping the repository structure so the write-up matches how the code is actually organized.

The repo is a library of fault-tolerance modules, not a runnable app. I’ll write that up from the Gradle layout, module dependencies, and where the tests actually live.

I wrote this up in `CODEBASE.md` at the repository root.

Resilience4j is a Java 21 fault-tolerance library. It wraps your own functions with circuit breaker, retry, rate limiter, bulkhead, time limiter, cache, and hedge. There is no application to start in this repo. You build and test it with the Gradle wrapper.

The modules split into four layers:

- **Core** holds registries, events, and shared utilities. Each pattern module depends on it and does not call the other patterns.
- **`resilience4j-all`** is where they stack, through the `Decorators` builder. Order in the builder is the wrap order.
- **Adapters** (Spring 6, Spring Boot 3 and 4, Micronaut, Feign, Reactor, RxJava 2 and 3, Kotlin, Vavr) call those same pattern APIs. They do not reimplement them.
- **Metrics** (Dropwizard and Micrometer) and the circular event consumer listen to events the patterns publish.

Hedge is the outlier. It depends only on core. `Decorators`, Spring, Micronaut, Feign, Kotlin, the reactive adapters, both metrics modules, and the BOM do not reference it. The root readme also mentions Ratpack and Vert.x, and those modules are not in this checkout.

Every module that contains behavior has tests (JUnit 5, Spock for Micronaut, Kotlin tests for the Kotlin module). Four projects do not: `resilience4j-annotations`, `resilience4j-micronaut-annotation`, `resilience4j-bom`, and `resilience4j-test`. The file has per-module file counts. I did not run `./gradlew test` while writing it.

Locally, with JDK 21:

```bash
./gradlew test
./gradlew check
```

The `Dockerfile` installs Java 11 for Gitpod, which does not match the Java 21 toolchain in `build.gradle`.

---

**User**

Investigate whether the Retry decorator present in this library has jitter functionality or not. 
If not we need to find a configurable way to add jitter to retry instead of fixed "waitDuration". 
Cases to keep in mind:
* Different jitter strategies should be supported
* Different downstreams can have same jitter, effectively destroying its purpose. We need to find a way to minimize/mitigate 0 or same calculated jitter on retries. 

Do not implement , pls create plan for this

---

**Grok Build**

I'll look through the Retry module's wait-interval code to see whether jitter already exists and where a configurable strategy would plug in.

Jitter is already optional, and only as one symmetric spread. I’ll confirm how that is wired into Retry and the config properties before proposing a strategy that also avoids identical waits across downstreams.

---

**User**

also i want support that i can pass a jitterMs parameter in the config. This value will be passed be client, and we should always apply some randomization/salt on top of it. can you edit the plan to include this additonal feature as well

---

**Grok Build**

I'll add a client-supplied `jitterMs` to the plan, with the library always salting that value so two downstreams don't reuse it unchanged.

The client value should be a budget, not a fixed delay. I'll update the plan so `jitterMs` is always salted before it is added to the wait.

The plan now includes a client-supplied `jitterMs`. It is a budget, not a fixed delay added to every retry.

When `jitterMs` is set, the extra wait is a per-call random draw in `[0, jitterMs]` plus a name-and-seed phase. The same `jitterMs` on two downstreams does not produce the same extra wait, and a draw of 0 is not left as 0. The salt can extend the budget by at most a small span, so the results are not clipped back into one shared bucket.

It composes with the strategies:

- `jitterMs` alone means `wait = base + salted(jitterMs)`, including on today's fixed `waitDuration`.
- `jitterMs` together with `full`, `randomized`, or `decorrelated` means the strategy runs first, then the salted client budget is added.
- `0` or omitting it leaves this term out. A negative value is rejected.

The property is `jitterMs` on the retry config, next to `jitterStrategy`, and it is covered by the same Spring, Micronaut, and commons-configuration mapping.

---

**User**

we should have proper validation for user supplied jitterMs:
- check for null values
- negative values

Add any additional validations you can think of

---

**Grok Build**

I'll tighten the plan so an explicit `jitterMs` is rejected when it is null, negative, or otherwise not a usable budget. The property stays optional only when it is left unset.

The plan now validates an explicit `jitterMs` before the retry config is built. Leaving the setting out still turns the extra term off. Passing a value that fails these checks is rejected.

| Input | Result |
| --- | --- |
| Omitted | Feature off |
| `null`, YAML `null`, or a blank string | Rejected |
| Negative | Rejected |
| `0` | Rejected, because there is no positive budget to salt |
| Fractions, `50ms`, booleans, or other non-integers | Rejected |
| Above `Integer.MAX_VALUE - saltSpan` | Rejected, so the random bound and the salt addition cannot overflow |

The builder takes a `Long` so a null argument is visible. The same helper is used by the builder, the Spring property setter, and commons-configuration. If `base + extra` would overflow a `long` at wait time, the wait is clamped to `Long.MAX_VALUE - phase` so callers do not all land on the same maximum.

---

**User**

Implement the plan as specified, it is attached for your reference. Do NOT edit the plan file itself.

To-do's from the plan have already been created. Do not create them again. Mark them as in_progress as you work, starting with the first one. Don't stop until you have completed all the to-dos.

---

**Grok Build**

I'll start with the jitter calculator in core, then wire it into retry config, the retry context, and the property mapping.

The default wait stays fixed. I'll add a separate jitter calculator and thread it through retry so a client `jitterMs` is always salted.

Two setters for the same property would make Spring bind the wrong one. I'll keep a single setter and parse raw config text before it.

Retry waits can now be spread with a configurable jitter layer. The default is still a fixed wait, so existing configs behave as they do today.

The base interval stays fixed or exponential. Jitter is applied afterward, inside each retry call, using that call's own random seed. A shared retry instance does not share one jitter sequence across concurrent calls.

**Strategies**

- `none` leaves the base wait unchanged.
- `randomized` is the existing symmetric band. `enableRandomizedWait: true` still selects this when `jitterStrategy` is not set.
- `full` draws uniformly from 1ms through the base interval.
- `decorrelated` draws between the base and three times the previous wait for that call.

**Client `jitterMs`**

`jitterMs` is a budget, not a fixed delay. Each wait draws from `[0, jitterMs)` and adds a salt from the retry name and the call seed. Two downstreams that both set `jitterMs: 50` do not get the same extra wait. It can be used alone, or after any strategy.

```java
RetryConfig.custom()
    .waitDuration(Duration.ofMillis(200))
    .jitterMs(50L)
    .jitter(JitterConfig.of(JitterStrategy.FULL).minSpread(Duration.ofMillis(20)))
    .build();
```

```yaml
resilience4j.retry.instances.payment:
  waitDuration: 200ms
  jitterStrategy: full
  jitterMs: 50
  jitterMinSpread: 20ms
```

An explicit `jitterMs` is rejected when it is null, blank, zero, negative, fractional, non-numeric, or too large to fit the salt (`Integer.MAX_VALUE` minus the salt span). Leaving it unset turns that extra term off.

Retry, configuration, and commons-configuration tests for this behavior passed, including the existing retry suites.

