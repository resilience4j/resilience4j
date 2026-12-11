/*
 *
 *  Copyright 2026
 *
 *  Licensed under the Apache License, Version 2.0 (the "License");
 *  you may not use this file except in compliance with the License.
 *  You may obtain a copy of the License at
 *
 *         http://www.apache.org/licenses/LICENSE-2.0
 *
 *  Unless required by applicable law or agreed to in writing, software
 *  distributed under the License is distributed on an "AS IS" BASIS,
 *  WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 *  See the License for the specific language governing permissions and
 *  limitations under the License.
 *
 *
 */
package io.github.resilience4j.retry.internal;

import io.github.resilience4j.core.functions.CheckedConsumer;
import io.github.resilience4j.retry.MaxRetriesExceededException;
import io.github.resilience4j.retry.Retry;
import io.github.resilience4j.retry.RetryConfig;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.time.Duration;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Supplier;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Tests the call, retry and wait durations recorded by {@link RetryImpl}. A fake clock is used:
 * each attempt advances it by {@link #ATTEMPT_MILLIS} and each wait by the configured interval,
 * so every expected duration can be computed exactly.
 */
class RetryTimingMetricsTest {

    private static final long ATTEMPT_MILLIS = 10;
    private static final Duration WAIT = Duration.ofMillis(100);

    private final AtomicLong clockNanos = new AtomicLong();
    private CheckedConsumer<Long> originalSleepFunction;

    @BeforeEach
    void setUp() {
        originalSleepFunction = RetryImpl.sleepFunction;
        RetryImpl.sleepFunction = this::advanceClock;
    }

    @AfterEach
    void tearDown() {
        RetryImpl.sleepFunction = originalSleepFunction;
    }

    @Test
    void shouldTimeCallThatSucceedsOnFirstAttempt() {
        Retry retry = retry(RetryConfig.custom().waitDuration(WAIT).build());

        retry.executeSupplier(succeedingAfterFailures(0));

        Retry.Metrics metrics = retry.getMetrics();
        assertThat(metrics.getNumberOfTimedCalls()).isEqualTo(1);
        assertThat(metrics.getTotalCallDuration()).isEqualTo(Duration.ofMillis(10));
        assertThat(metrics.getAverageCallDuration()).isEqualTo(Duration.ofMillis(10));
        assertThat(metrics.getNumberOfRetriedCalls()).isZero();
        assertThat(metrics.getTotalRetryDuration()).isZero();
        assertThat(metrics.getAverageRetryDuration()).isZero();
        assertThat(metrics.getNumberOfWaits()).isZero();
        assertThat(metrics.getTotalWaitDuration()).isZero();
        assertThat(metrics.getAverageWaitDuration()).isZero();
    }

    @Test
    void shouldTimeCallThatSucceedsAfterRetries() {
        Retry retry = retry(RetryConfig.custom().maxAttempts(3).waitDuration(WAIT).build());

        retry.executeSupplier(succeedingAfterFailures(2));

        // attempt(10) + wait(100) + attempt(10) + wait(100) + attempt(10)
        Retry.Metrics metrics = retry.getMetrics();
        assertThat(metrics.getNumberOfTimedCalls()).isEqualTo(1);
        assertThat(metrics.getTotalCallDuration()).isEqualTo(Duration.ofMillis(230));
        // everything after the first attempt
        assertThat(metrics.getNumberOfRetriedCalls()).isEqualTo(1);
        assertThat(metrics.getTotalRetryDuration()).isEqualTo(Duration.ofMillis(220));
        assertThat(metrics.getAverageRetryDuration()).isEqualTo(Duration.ofMillis(220));
        assertThat(metrics.getNumberOfWaits()).isEqualTo(2);
        assertThat(metrics.getTotalWaitDuration()).isEqualTo(Duration.ofMillis(200));
        assertThat(metrics.getAverageWaitDuration()).isEqualTo(WAIT);
    }

    @Test
    void shouldTimeCallThatFailsAfterAllAttempts() {
        Retry retry = retry(RetryConfig.custom().maxAttempts(3).waitDuration(WAIT).build());

        assertThatThrownBy(() -> retry.executeSupplier(succeedingAfterFailures(5)))
            .isInstanceOf(IllegalStateException.class);

        Retry.Metrics metrics = retry.getMetrics();
        assertThat(metrics.getNumberOfTimedCalls()).isEqualTo(1);
        assertThat(metrics.getTotalCallDuration()).isEqualTo(Duration.ofMillis(230));
        assertThat(metrics.getNumberOfRetriedCalls()).isEqualTo(1);
        assertThat(metrics.getTotalRetryDuration()).isEqualTo(Duration.ofMillis(220));
        assertThat(metrics.getNumberOfWaits()).isEqualTo(2);
    }

    @Test
    void shouldTimeCheckedExceptionPathAfterAllAttempts() {
        Retry retry = retry(RetryConfig.custom().maxAttempts(2).waitDuration(WAIT).build());

        assertThatThrownBy(() -> retry.executeCallable(() -> {
            advanceClock(ATTEMPT_MILLIS);
            throw new IOException("down");
        })).isInstanceOf(IOException.class);

        Retry.Metrics metrics = retry.getMetrics();
        assertThat(metrics.getNumberOfTimedCalls()).isEqualTo(1);
        assertThat(metrics.getTotalCallDuration()).isEqualTo(Duration.ofMillis(120));
        assertThat(metrics.getTotalRetryDuration()).isEqualTo(Duration.ofMillis(110));
        assertThat(metrics.getNumberOfWaits()).isEqualTo(1);
    }

    @Test
    void shouldTimeCallFailingWithIgnoredExceptionWithoutCountingARetry() {
        Retry retry = retry(RetryConfig.custom()
            .waitDuration(WAIT)
            .ignoreExceptions(IllegalArgumentException.class)
            .build());

        assertThatThrownBy(() -> retry.executeSupplier(() -> {
            advanceClock(ATTEMPT_MILLIS);
            throw new IllegalArgumentException("not retryable");
        })).isInstanceOf(IllegalArgumentException.class);

        Retry.Metrics metrics = retry.getMetrics();
        assertThat(metrics.getNumberOfTimedCalls()).isEqualTo(1);
        assertThat(metrics.getTotalCallDuration()).isEqualTo(Duration.ofMillis(10));
        assertThat(metrics.getNumberOfRetriedCalls()).isZero();
        assertThat(metrics.getNumberOfWaits()).isZero();
    }

    @Test
    void shouldNotCountARetryWhenMaxAttemptsIsOne() {
        Retry retry = retry(RetryConfig.custom().maxAttempts(1).waitDuration(WAIT).build());

        assertThatThrownBy(() -> retry.executeSupplier(succeedingAfterFailures(1)))
            .isInstanceOf(IllegalStateException.class);

        Retry.Metrics metrics = retry.getMetrics();
        assertThat(metrics.getNumberOfTimedCalls()).isEqualTo(1);
        assertThat(metrics.getTotalCallDuration()).isEqualTo(Duration.ofMillis(10));
        assertThat(metrics.getNumberOfRetriedCalls()).isZero();
        assertThat(metrics.getTotalRetryDuration()).isZero();
        assertThat(metrics.getNumberOfWaits()).isZero();
    }

    @Test
    void shouldTimeResultRetriesOnlyOnceWhenAttemptsRunOut() {
        Retry retry = retry(RetryConfig.<String>custom()
            .maxAttempts(3)
            .waitDuration(WAIT)
            .retryOnResult("bad"::equals)
            .build());

        String result = retry.executeSupplier(() -> {
            advanceClock(ATTEMPT_MILLIS);
            return "bad";
        });

        assertThat(result).isEqualTo("bad");
        Retry.Metrics metrics = retry.getMetrics();
        // onResult and onComplete both run on the last attempt; the call must be timed once
        assertThat(metrics.getNumberOfTimedCalls()).isEqualTo(1);
        assertThat(metrics.getTotalCallDuration()).isEqualTo(Duration.ofMillis(230));
        assertThat(metrics.getNumberOfRetriedCalls()).isEqualTo(1);
        assertThat(metrics.getTotalRetryDuration()).isEqualTo(Duration.ofMillis(220));
        assertThat(metrics.getNumberOfWaits()).isEqualTo(2);
    }

    @Test
    void shouldTimeCallThatFailsWithMaxRetriesExceeded() {
        Retry retry = retry(RetryConfig.<String>custom()
            .maxAttempts(2)
            .waitDuration(WAIT)
            .retryOnResult("bad"::equals)
            .failAfterMaxAttempts(true)
            .build());

        assertThatThrownBy(() -> retry.executeSupplier(() -> {
            advanceClock(ATTEMPT_MILLIS);
            return "bad";
        })).isInstanceOf(MaxRetriesExceededException.class);

        Retry.Metrics metrics = retry.getMetrics();
        assertThat(metrics.getNumberOfTimedCalls()).isEqualTo(1);
        assertThat(metrics.getTotalCallDuration()).isEqualTo(Duration.ofMillis(120));
    }

    @Test
    void shouldTimeCallWhoseWaitIsInterrupted() {
        RetryImpl.sleepFunction = millis -> {
            throw new InterruptedException("stop");
        };
        Retry retry = retry(RetryConfig.custom().maxAttempts(3).waitDuration(WAIT).build());

        try {
            assertThatThrownBy(() -> retry.executeSupplier(succeedingAfterFailures(1)))
                .isInstanceOf(IllegalStateException.class);
        } finally {
            // the retry restores the interrupt flag; clear it so other tests are not affected
            Thread.interrupted();
        }

        Retry.Metrics metrics = retry.getMetrics();
        assertThat(metrics.getNumberOfTimedCalls()).isEqualTo(1);
        assertThat(metrics.getTotalCallDuration()).isEqualTo(Duration.ofMillis(10));
        assertThat(metrics.getNumberOfWaits()).isZero();
        assertThat(metrics.getNumberOfRetriedCalls()).isZero();
    }

    @Test
    void shouldAverageAndRankDurationsAcrossCalls() {
        Retry retry = retry(RetryConfig.custom().waitDuration(WAIT).build());

        for (int millis = 1; millis <= 100; millis++) {
            final long callMillis = millis;
            retry.executeSupplier(() -> {
                advanceClock(callMillis);
                return "ok";
            });
        }

        Retry.Metrics metrics = retry.getMetrics();
        assertThat(metrics.getNumberOfTimedCalls()).isEqualTo(100);
        assertThat(metrics.getTotalCallDuration()).isEqualTo(Duration.ofMillis(5050));
        assertThat(metrics.getAverageCallDuration()).isEqualTo(Duration.ofMillis(50).plusNanos(500_000));
        assertThat(metrics.getCallDurationPercentile(0.5)).isEqualTo(Duration.ofMillis(50));
        assertThat(metrics.getCallDurationPercentile(0.95)).isEqualTo(Duration.ofMillis(95));
    }

    @Test
    void shouldReturnZeroPercentileBeforeAnyCall() {
        Retry retry = retry(RetryConfig.ofDefaults());

        assertThat(retry.getMetrics().getCallDurationPercentile(0.95)).isZero();
        assertThatThrownBy(() -> retry.getMetrics().getCallDurationPercentile(0))
            .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void shouldTimeAsyncCallThatSucceedsAfterRetry() throws Exception {
        // async waits are real scheduler delays, so this test uses the real clock
        ScheduledExecutorService scheduler = Executors.newSingleThreadScheduledExecutor();
        try {
            Retry retry = Retry.of("async", RetryConfig.custom()
                .maxAttempts(3)
                .waitDuration(Duration.ofMillis(20))
                .build());
            AtomicInteger attempts = new AtomicInteger();

            String result = retry.executeCompletionStage(scheduler, () ->
                    attempts.incrementAndGet() == 1
                        ? CompletableFuture.failedFuture(new IllegalStateException("first"))
                        : CompletableFuture.completedFuture("ok"))
                .toCompletableFuture().get(5, TimeUnit.SECONDS);

            assertThat(result).isEqualTo("ok");
            Retry.Metrics metrics = retry.getMetrics();
            assertThat(metrics.getNumberOfTimedCalls()).isEqualTo(1);
            assertThat(metrics.getNumberOfRetriedCalls()).isEqualTo(1);
            assertThat(metrics.getNumberOfWaits()).isEqualTo(1);
            assertThat(metrics.getTotalWaitDuration()).isEqualTo(Duration.ofMillis(20));
            // the call cannot be shorter than the wait it contains
            assertThat(metrics.getTotalCallDuration()).isGreaterThanOrEqualTo(Duration.ofMillis(20));
            assertThat(metrics.getTotalRetryDuration()).isGreaterThanOrEqualTo(Duration.ofMillis(20));
        } finally {
            scheduler.shutdownNow();
        }
    }

    @Test
    void shouldTimeAsyncCallFailingWithIgnoredException() throws Exception {
        ScheduledExecutorService scheduler = Executors.newSingleThreadScheduledExecutor();
        try {
            Retry retry = Retry.of("async", RetryConfig.custom()
                .ignoreExceptions(IllegalArgumentException.class)
                .build());

            CompletableFuture<String> future = retry.<String>executeCompletionStage(scheduler,
                () -> CompletableFuture.failedFuture(new IllegalArgumentException("no")))
                .toCompletableFuture();

            assertThatThrownBy(() -> future.get(5, TimeUnit.SECONDS))
                .hasCauseInstanceOf(IllegalArgumentException.class);
            Retry.Metrics metrics = retry.getMetrics();
            assertThat(metrics.getNumberOfTimedCalls()).isEqualTo(1);
            assertThat(metrics.getNumberOfRetriedCalls()).isZero();
            assertThat(metrics.getNumberOfWaits()).isZero();
        } finally {
            scheduler.shutdownNow();
        }
    }

    @Test
    void shouldDefaultToZeroForCustomMetricsImplementations() {
        Retry.Metrics legacy = new Retry.Metrics() {
            @Override
            public long getNumberOfSuccessfulCallsWithoutRetryAttempt() {
                return 0;
            }

            @Override
            public long getNumberOfFailedCallsWithoutRetryAttempt() {
                return 0;
            }

            @Override
            public long getNumberOfSuccessfulCallsWithRetryAttempt() {
                return 0;
            }

            @Override
            public long getNumberOfFailedCallsWithRetryAttempt() {
                return 0;
            }

            @Override
            public long getNumberOfTotalCalls() {
                return 0;
            }
        };

        assertThat(legacy.getNumberOfTimedCalls()).isZero();
        assertThat(legacy.getAverageCallDuration()).isZero();
        assertThat(legacy.getCallDurationPercentile(0.5)).isZero();
        assertThat(legacy.getAverageRetryDuration()).isZero();
        assertThat(legacy.getAverageWaitDuration()).isZero();
    }

    private Retry retry(RetryConfig config) {
        return new RetryImpl<>("timed", config, Map.of(), clockNanos::get);
    }

    private void advanceClock(long millis) {
        clockNanos.addAndGet(TimeUnit.MILLISECONDS.toNanos(millis));
    }

    /** Each attempt takes {@link #ATTEMPT_MILLIS}; the first {@code failures} attempts throw. */
    private Supplier<String> succeedingAfterFailures(int failures) {
        AtomicInteger attempts = new AtomicInteger();
        return () -> {
            advanceClock(ATTEMPT_MILLIS);
            if (attempts.incrementAndGet() <= failures) {
                throw new IllegalStateException("attempt " + attempts.get() + " failed");
            }
            return "ok";
        };
    }
}
