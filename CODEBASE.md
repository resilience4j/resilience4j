# Resilience4j codebase

This note describes the tree in this repository. Resilience4j is a library: there is no application `main` to start. Callers depend on one or more Gradle modules and wrap their own functions.

Official usage docs live at [resilience4j.readme.io](https://resilience4j.readme.io/docs). The root `README.adoc` still mentions Ratpack and Vert.x add-ons. Those modules are not in `settings.gradle` in this checkout. Release notes mention an older `resilience4j-ratpack` module that is also absent here.

## What does the codebase do

Resilience4j is a fault-tolerance library for Java 21. It wraps a `Supplier`, `Callable`, `Function`, `Runnable`, or similar call with higher-order functions (decorators). Each decorator adds one resilience behavior and publishes events. Callers stack only the behaviors they need.

The behaviors implemented here are:

| Pattern | What it does |
| --- | --- |
| Circuit breaker | Stops calling a failing backend for a while (closed, open, half-open). |
| Retry | Repeats a failed call with a wait interval. |
| Rate limiter | Caps how many calls are allowed in a period. |
| Bulkhead | Caps concurrent calls (semaphore or thread-pool). |
| Time limiter | Fails a call that runs longer than a timeout. |
| Cache | Returns a stored result from a JSR-107 (JCache) cache. |
| Hedge | Starts an extra attempt if the first call is slow. Idempotent calls only. |
| Fallback | Supplies an alternate result after a failure. Implemented on the `Decorators` builder and in the Spring / Micronaut adapters, not as its own module. |

A typical direct call looks like this (from `resilience4j-all`):

```java
Supplier<String> decorated = Decorators.ofSupplier(supplier)
    .withCircuitBreaker(circuitBreaker)
    .withRetry(retry)
    .withBulkhead(bulkhead)
    .decorate();
```

Decorators are applied in builder order. The example above executes as `Bulkhead(Retry(CircuitBreaker(supplier)))`: the supplier runs first, then the circuit breaker records the outcome, then retry, then the bulkhead. Each decorator decides for itself which exceptions count as failures.

Instances are meant to be shared per remote backend (one circuit breaker named `"paymentService"`, another named `"inventoryService"`), usually through a `Registry` (`CircuitBreakerRegistry`, `RetryRegistry`, and so on). Registries live in the pattern modules and are built on `resilience4j-core`'s `Registry` / `AbstractRegistry`.

Group id is `io.github.resilience4j`. The version in source is `0.1.0-SNAPSHOT` unless Gradle is given `-Pversion=...`. CI derives a snapshot from the latest git tag.

## Main modules

`settings.gradle` includes 30 projects. They fall into four groups.

### Shared building blocks

| Module | Role |
| --- | --- |
| `resilience4j-core` | Shared types: `Registry`, registry events, `EventProcessor` / `EventConsumer`, `IntervalFunction`, checked functional interfaces, sliding-window metrics, thread-factory helpers, nullness annotations. Every pattern module depends on this. |
| `resilience4j-circularbuffer` | Fixed-capacity circular buffers (`CircularFifoBuffer`, `ConcurrentCircularFifoBuffer`). Used by the event consumer. |
| `resilience4j-consumer` | `CircularEventConsumer` and `EventConsumerRegistry`. Stores recent events in a circular buffer so Actuator-style endpoints can list them. |
| `resilience4j-annotations` | Runtime annotations only: `@CircuitBreaker`, `@Retry`, `@RateLimiter`, `@Bulkhead`, `@TimeLimiter`, `@Timer`. No behavior. Spring and Micronaut read these annotations. |
| `resilience4j-framework-common` | Config property objects and monitoring DTOs shared by Spring and Micronaut (and by commons-configuration). Depends on the main pattern modules plus Micrometer, not on Cache or Hedge. |
| `resilience4j-test` | Test helpers (`HelloWorldService` and similar) plus Vavr and RxJava 2 on the test classpath. Other modules depend on it from `testImplementation`. It is not a resilience pattern. |
| `resilience4j-bom` | A Gradle `java-platform` BOM that pins versions of the published artifacts. No Java sources. |

### Pattern modules

Each module exposes a public interface (`CircuitBreaker`, `Retry`, …), a config object, an in-memory registry, events, and `decorateSupplier` / `executeSupplier` style methods. Implementation classes sit in an `internal` package.

| Module | Public idea |
| --- | --- |
| `resilience4j-circuitbreaker` | State machine around a backend. |
| `resilience4j-retry` | Sync and async retry. |
| `resilience4j-ratelimiter` | Permit-based rate limit. |
| `resilience4j-bulkhead` | Semaphore bulkhead and `ThreadPoolBulkhead`. |
| `resilience4j-timelimiter` | Timeout around a `CompletionStage` or blocking call. |
| `resilience4j-cache` | Decorator over `javax.cache.Cache`. |
| `resilience4j-hedge` | Extra in-flight attempt when the primary call is slow. Depends only on `resilience4j-core`. |

`resilience4j-all` re-exports bulkhead, cache, circuit breaker, Micrometer timer, rate limiter, retry, and time limiter, and adds `io.github.resilience4j.decorators.Decorators`, the builder that stacks them. Hedge is not part of `resilience4j-all` or `Decorators`.

### Metrics

| Module | Backend |
| --- | --- |
| `resilience4j-metrics` | [Dropwizard Metrics](http://metrics.dropwizard.io). Publishers for circuit breaker, retry, rate limiter, bulkhead (including thread-pool), and time limiter. Pattern modules are `compileOnly`, so you add the pattern jars you actually use. |
| `resilience4j-micrometer` | [Micrometer](https://micrometer.io). Same patterns, plus a `Timer` decorator that `Decorators.withTimer` and the `@Timer` annotation use. This is what the Spring Boot starters pull in. |

Neither metrics module references Hedge or Cache.

### Adapters

| Module | Role |
| --- | --- |
| `resilience4j-spring6` | Spring Framework 6 AOP. One aspect per annotation (`CircuitBreakerAspect`, `RetryAspect`, `RateLimiterAspect`, `BulkheadAspect`, `TimeLimiterAspect`, `TimerAspect`). Aspects look up a named instance from the matching registry, run the method through that instance, and optionally call a fallback. Optional extensions decorate Reactor, RxJava 2, and RxJava 3 return types. |
| `resilience4j-spring-boot3` | Spring Boot 3 autoconfiguration, health indicators, and Actuator endpoints. Depends on `resilience4j-spring6` and `resilience4j-micrometer`. |
| `resilience4j-spring-boot4` | Same idea for Spring Boot 4. |
| `resilience4j-micronaut` | Micronaut interceptors and factories. Patterns are `compileOnly`; the app supplies the pattern jars it uses. Tests are Spock. |
| `resilience4j-micronaut-annotation` | Annotation processors that remap Resilience4j annotations for Micronaut. Used as a test annotation processor by `resilience4j-micronaut`. |
| `resilience4j-feign` | `FeignDecorators` and `Resilience4jFeign.capability(...)` so a Feign client runs through circuit breaker, rate limiter, retry, and bulkhead. |
| `resilience4j-reactor` | Reactor operators/transformers for bulkhead, circuit breaker, rate limiter, retry, time limiter, and the Micrometer timer. |
| `resilience4j-rxjava2` | The same operators for RxJava 2. |
| `resilience4j-rxjava3` | The same operators for RxJava 3. |
| `resilience4j-kotlin` | Kotlin extensions for coroutines and `Flow` over bulkhead, circuit breaker, rate limiter, retry, time limiter, and the Micrometer timer. Pattern modules are `compileOnly`. |
| `resilience4j-vavr` | Vavr (`Try`, checked functions) wrappers. Depends on bulkhead, cache, circuit breaker, rate limiter, retry, and Dropwizard `resilience4j-metrics`. |
| `resilience4j-commons-configuration` | Builds registries from Apache Commons Configuration 2 (YAML via Jackson is a runtime dependency). Covers circuit breaker, retry, rate limiter, bulkhead, and time limiter. Depends on `resilience4j-framework-common`. |

The BOM constraints in `resilience4j-bom/build.gradle` list most artifacts. They do not list `resilience4j-hedge` or `resilience4j-commons-configuration`. I did not find another place in this repo that publishes version constraints for those two.

## How do modules interact with each other

There is no runtime bus between modules. Interaction is compile-time dependencies plus a few call patterns.

**Patterns sit on core.** Circuit breaker, retry, rate limiter, bulkhead, time limiter, cache, and hedge each `api`-depend on `resilience4j-core`. They use its registry store, event processor, interval functions, and checked functional types. They do not call each other. Stacking happens outside them, in `Decorators` or in user code that nests `decorateSupplier` calls.

**`resilience4j-all` is the composition point for plain Java.** `Decorators` holds a `Supplier` (or function, runnable, callable, consumer, completion stage) and replaces it with the decorated version from each pattern. Order is the order of the builder chain. Hedge has no `withHedge` method on that builder. Cache is supported (`withCache`) and turns the supplier into a function keyed by the cache key.

**Events flow outward.** Each pattern exposes an event publisher (`EventPublisher` / `EventConsumer` from core). Three kinds of listeners attach to it:

- `resilience4j-metrics` and `resilience4j-micrometer` register gauges and timers.
- `resilience4j-consumer` keeps a fixed-size history in `resilience4j-circularbuffer`.
- Spring Boot Actuator endpoints, built on `resilience4j-framework-common` DTOs, read that history.

**Framework adapters do not reimplement the patterns.** They read an annotation, resolve a name (Spring also resolves SpEL), fetch the instance from a registry, and call the same `decorate*` API.

Spring Boot 3 and 4 autoconfigure the registries and aspects from `resilience4j-spring6`, bind `resilience4j.*` properties through `resilience4j-framework-common`, and expose health and event endpoints. Micronaut does the analogous job with interceptors. `resilience4j-micronaut-annotation` only rewrites annotations at compile time; `resilience4j-micronaut` performs the calls.

`resilience4j-commons-configuration` is another way to fill those same registries, from a Commons Configuration tree instead of Spring properties. It goes through `resilience4j-framework-common` config types.

**Reactive, Kotlin, Vavr, and Feign are alternate entry points onto the same pattern objects.** Reactor and RxJava modules wrap a `Publisher` / `Observable` / `Flowable` with an operator that delegates to the pattern. Kotlin adds coroutine and `Flow` helpers. Vavr adapts checked functions and `Try`. Feign installs an invocation handler that runs each client method through `FeignDecorators`.

**What is left standalone.** From the Gradle files and a search of adapter sources:

- Hedge is callable only through `resilience4j-hedge` itself. Spring, Micronaut, Feign, Kotlin, Reactor, RxJava, both metrics modules, `Decorators`, and the BOM do not reference it.
- Cache is on `Decorators` and in `resilience4j-vavr`. It has no Spring or Micronaut annotation in `resilience4j-annotations`.
- Kotlin, Reactor, and RxJava do not wrap Cache or Hedge.
- Feign's Gradle dependencies are bulkhead, circuit breaker, rate limiter, and retry.

## Flow diagram

Arrows point from a module to the module it calls or depends on.

```mermaid
flowchart TB
  subgraph entry [Entry points]
    user[Application code]
    all["resilience4j-all<br/>Decorators"]
    feign[resilience4j-feign]
    vavr[resilience4j-vavr]
    kotlin[resilience4j-kotlin]
    reactor[resilience4j-reactor]
    rx2[resilience4j-rxjava2]
    rx3[resilience4j-rxjava3]
  end

  subgraph frameworks [Framework adapters]
    boot3[resilience4j-spring-boot3]
    boot4[resilience4j-spring-boot4]
    spring6[resilience4j-spring6]
    mn[resilience4j-micronaut]
    mna[resilience4j-micronaut-annotation]
    ann[resilience4j-annotations]
    commons[resilience4j-commons-configuration]
    fwc[resilience4j-framework-common]
  end

  subgraph patterns [Pattern modules]
    cb[resilience4j-circuitbreaker]
    retry[resilience4j-retry]
    rl[resilience4j-ratelimiter]
    bh[resilience4j-bulkhead]
    tl[resilience4j-timelimiter]
    cache[resilience4j-cache]
    hedge[resilience4j-hedge]
  end

  subgraph observe [Events and metrics]
    metrics[resilience4j-metrics]
    micro[resilience4j-micrometer]
    consumer[resilience4j-consumer]
    cbuf[resilience4j-circularbuffer]
  end

  core[resilience4j-core]

  user --> all
  user --> hedge
  all --> cb
  all --> retry
  all --> rl
  all --> bh
  all --> tl
  all --> cache
  all --> micro

  feign --> cb
  feign --> retry
  feign --> rl
  feign --> bh
  vavr --> cb
  vavr --> retry
  vavr --> rl
  vavr --> bh
  vavr --> cache
  vavr --> metrics
  kotlin --> cb
  kotlin --> retry
  kotlin --> rl
  kotlin --> bh
  kotlin --> tl
  kotlin --> micro
  reactor --> cb
  reactor --> retry
  reactor --> rl
  reactor --> bh
  reactor --> tl
  reactor --> micro
  rx2 --> cb
  rx2 --> retry
  rx2 --> rl
  rx2 --> bh
  rx2 --> tl
  rx2 --> micro
  rx3 --> cb
  rx3 --> retry
  rx3 --> rl
  rx3 --> bh
  rx3 --> tl
  rx3 --> micro

  boot3 --> spring6
  boot4 --> spring6
  boot3 --> micro
  boot4 --> micro
  spring6 --> ann
  spring6 --> fwc
  spring6 --> consumer
  spring6 -.-> reactor
  spring6 -.-> rx2
  spring6 -.-> rx3
  mn --> ann
  mn --> fwc
  mn -.-> mna
  commons --> fwc

  fwc --> cb
  fwc --> retry
  fwc --> rl
  fwc --> bh
  fwc --> tl
  fwc --> micro

  cb --> core
  retry --> core
  rl --> core
  bh --> core
  tl --> core
  cache --> core
  hedge --> core

  metrics --> cb
  metrics --> retry
  metrics --> rl
  metrics --> bh
  metrics --> tl
  micro --> cb
  micro --> retry
  micro --> rl
  micro --> bh
  micro --> tl
  consumer --> cbuf
  consumer --> core
```

Dotted arrows are optional. Spring aspects link Reactor and RxJava only when those return types are on the classpath (`compileOnly` in Gradle, wired in tests). Micronaut uses the annotation processors at compile time; the interceptors call the pattern modules the application chose to add.

A single decorated call, once it is inside a pattern, looks like this:

```mermaid
sequenceDiagram
  participant Caller
  participant Decorators as resilience4j-all Decorators
  participant Bulkhead
  participant Retry
  participant CircuitBreaker
  participant Backend
  participant Events as Event publisher
  participant Metrics as metrics or micrometer

  Caller->>Decorators: decorate() then get()
  Decorators->>Bulkhead: acquire permission
  Bulkhead->>Retry: call
  Retry->>CircuitBreaker: call
  CircuitBreaker->>Backend: call
  Backend-->>CircuitBreaker: result or error
  CircuitBreaker-->>Events: success or error event
  Events-->>Metrics: update gauges
  CircuitBreaker-->>Retry: result or error
  Retry-->>Bulkhead: result or another attempt
  Bulkhead-->>Caller: result
```

That order matches the builder order in the `Decorators` javadoc: the last `with*` wraps the previous ones. A different chain order produces a different nesting. Spring aspect order is separate and configurable (`*AspectOrder` properties); the Spring Boot 3 readme warns that the default order can put `@Retry` outside `@CircuitBreaker`.

## Steps to run this locally

This repository builds and tests the library. It does not start a service. A Spring Boot sample is linked from `README.adoc` as a separate repository (`resilience4j-spring-boot3-demo`), and that sample is not in this tree.

Requirements observed in this repo:

- JDK 21. `build.gradle` sets `sourceCompatibility` and `targetCompatibility` to 21. CI (`.github/workflows/gradle-build.yml`) uses Temurin 21. This machine has OpenJDK 21.
- The Gradle wrapper is Gradle 9.4.1 (`gradle/wrapper/gradle-wrapper.properties`). Use `./gradlew`, not a system Gradle.
- Network access on the first run so Gradle can download dependencies from Maven Central.

`Dockerfile` is a Gitpod image that installs Java 11. That does not match the Java 21 toolchain above. I would not use that image as the local JDK for this tree.

From the repository root:

```bash
# Compile main and test sources (also what .gitpod.yml runs)
./gradlew compileJava compileTestJava

# Run unit tests for every module
./gradlew test

# What CI runs on pull requests: tests plus the aggregated JaCoCo report
./gradlew check

# One module
./gradlew :resilience4j-circuitbreaker:test

# Build jars
./gradlew assemble
```

`./gradlew tasks` lists the rest. Publishing to Sonatype (`publishAllPublicationsToSonatypeRepository`) needs `GPG_KEY`, `GPG_PASSPHRASE`, and Sonatype credentials. Those are only used in CI on `master`.

I did not run `./gradlew test` or `./gradlew check` while writing this file, so this note does not claim the suite is currently green. CI on `master` and on pull requests runs `./gradlew check` with JDK 21.

## Are there unit tests for each module

Yes for every module that contains behavior. Tests use JUnit Platform (JUnit 5), AssertJ, and BDDMockito, as described in `CONTRIBUTING.adoc`. `resilience4j-micronaut` uses Spock. `resilience4j-kotlin` tests are Kotlin. The root build retries failed tests up to 3 times (`maxRetries = 3`). JaCoCo is applied to all projects, with an aggregated report task `testCodeCoverageReport`.

Counts below are files on disk, not individual `@Test` methods. Java counts are `*Test.java` under `src/test`. A file can hold many tests. Some files are fixtures rather than tests (`HelloWorldService`, exception types).

| Module | Tests in this tree |
| --- | --- |
| `resilience4j-core` | Yes. 27 Java test files, plus test fixtures used by other modules. |
| `resilience4j-circuitbreaker` | Yes. 22 Java test files. |
| `resilience4j-retry` | Yes. 13 Java test files. |
| `resilience4j-ratelimiter` | Yes. 13 Java test files. |
| `resilience4j-bulkhead` | Yes. 12 Java test files. |
| `resilience4j-timelimiter` | Yes. 6 Java test files. |
| `resilience4j-cache` | Yes. 6 Java test files. |
| `resilience4j-hedge` | Yes. 10 Java test files. |
| `resilience4j-circularbuffer` | Yes. 2 Java test files. |
| `resilience4j-consumer` | Yes. 2 Java test files. The tests pull in `resilience4j-circuitbreaker` as a sample event source. |
| `resilience4j-all` | Yes. 1 Java test file (`DecoratorsTest`). The patterns it re-exports are tested in their own modules. |
| `resilience4j-metrics` | Yes. 17 Java test files. |
| `resilience4j-micrometer` | Yes. 19 Java test files, plus a test fixture. |
| `resilience4j-framework-common` | Yes. 16 Java test files. |
| `resilience4j-commons-configuration` | Yes. 12 Java test files. |
| `resilience4j-spring6` | Yes. 54 Java test files, including aspect and recovery tests and Reactor / RxJava extension tests. |
| `resilience4j-spring-boot3` | Yes. 37 Java test files. |
| `resilience4j-spring-boot4` | Yes. 38 Java test files. |
| `resilience4j-feign` | Yes. 11 Java test files. |
| `resilience4j-reactor` | Yes. 13 Java test files. |
| `resilience4j-rxjava2` | Yes. 26 Java test files. |
| `resilience4j-rxjava3` | Yes. 26 Java test files. |
| `resilience4j-kotlin` | Yes. About 20 Kotlin test files under `src/test/kotlin` (coroutines, `Flow`, and some core metrics concurrency tests). |
| `resilience4j-vavr` | Yes. 9 Java test files. |
| `resilience4j-micronaut` | Yes. About 23 Spock `*Spec.groovy` files under `src/test/groovy`, plus shared test types. These are integration-style Micronaut tests, not JUnit classes. |
| `resilience4j-annotations` | No tests. The module is six annotation types and no executable logic. Behavior is tested in `resilience4j-spring6` and `resilience4j-micronaut`. |
| `resilience4j-micronaut-annotation` | No tests in that module. `resilience4j-micronaut` puts it on `testAnnotationProcessor`, so the processors are exercised when the Micronaut specs compile. I did not find a direct unit test of each remapper class. |
| `resilience4j-bom` | No sources and no tests. It only publishes dependency constraints. |
| `resilience4j-test` | No tests of its own. It exists so other modules can share test helpers. Sonar is skipped for this project (`sonarqube.skipProject = true` in its `build.gradle`). |

The JMH plugin (`me.champeau.jmh`) is applied to the library modules. `resilience4j-core/build.gradle` has a small `jmh` block. I did not inventory benchmark classes; they are separate from the unit tests above.
