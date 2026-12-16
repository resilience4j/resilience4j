/*
 *
 *  Copyright 2026 Robert Winkler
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
package io.github.resilience4j.circuitbreaker.internal;

import com.statemachinesystems.mockclock.MockClock;
import io.github.resilience4j.circuitbreaker.CircuitBreakerConfig.SlidingWindowSynchronizationStrategy;
import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import io.github.resilience4j.circuitbreaker.CircuitBreakerConfig;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;


import java.time.ZoneId;

import java.util.concurrent.TimeUnit;
import java.util.stream.Stream;

import static io.github.resilience4j.circuitbreaker.internal.CircuitBreakerMetrics.Result;
import static org.assertj.core.api.Assertions.assertThat;


class CircuitBreakerMetricsTest {

    private static Stream<SlidingWindowSynchronizationStrategy> slidingWindowConfig() {
        return Stream.of(SlidingWindowSynchronizationStrategy.values());
    }

    @ParameterizedTest
    @MethodSource("slidingWindowConfig")
    void circuitBreakerMetrics(SlidingWindowSynchronizationStrategy slidingWindowSynchronizationStrategy) {
        CircuitBreakerConfig circuitBreakerConfig = CircuitBreakerConfig.custom()
            .clock(MockClock.at(2019, 1, 1, 12, 0, 0, ZoneId.of("UTC")))
            .slidingWindow(
                10,
                10,
                CircuitBreakerConfig.SlidingWindowType.COUNT_BASED,
                slidingWindowSynchronizationStrategy
            )
            .build();

        CircuitBreakerMetrics circuitBreakerMetrics = CircuitBreakerMetrics
            .forClosed(circuitBreakerConfig);

        circuitBreakerMetrics.onSuccess(0, TimeUnit.NANOSECONDS);
        circuitBreakerMetrics.onSuccess(0, TimeUnit.NANOSECONDS);
        circuitBreakerMetrics.onError(0, TimeUnit.NANOSECONDS);
        Result result = circuitBreakerMetrics.onError(0, TimeUnit.NANOSECONDS);

        circuitBreakerMetrics.onCallNotPermitted();
        circuitBreakerMetrics.onCallNotPermitted();

        assertThat(circuitBreakerMetrics.getNumberOfBufferedCalls()).isEqualTo(4);
        assertThat(circuitBreakerMetrics.getNumberOfFailedCalls()).isEqualTo(2);
        assertThat(circuitBreakerMetrics.getNumberOfSuccessfulCalls()).isEqualTo(2);
        assertThat(circuitBreakerMetrics.getNumberOfNotPermittedCalls()).isEqualTo(2);

        // The failure rate must be -1, because the number of measured calls is below the buffer size of 10
        assertThat(circuitBreakerMetrics.getFailureRate()).isEqualTo(-1);
        assertThat(result)
            .isEqualTo(CircuitBreakerMetrics.Result.BELOW_MINIMUM_CALLS_THRESHOLD);

        circuitBreakerMetrics.onError(0, TimeUnit.NANOSECONDS);
        circuitBreakerMetrics.onError(0, TimeUnit.NANOSECONDS);
        circuitBreakerMetrics.onError(0, TimeUnit.NANOSECONDS);
        circuitBreakerMetrics.onError(0, TimeUnit.NANOSECONDS);
        circuitBreakerMetrics.onSuccess(0, TimeUnit.NANOSECONDS);
        circuitBreakerMetrics.onSuccess(0, TimeUnit.NANOSECONDS);
        circuitBreakerMetrics.onSuccess(0, TimeUnit.NANOSECONDS);
        result = circuitBreakerMetrics.onSuccess(0, TimeUnit.NANOSECONDS);

        // 12 calls have been recorded, but only 10 are stored in the sliding window. 4 successes and 6 failures.
        // The failure rate must be 60%, because the number of measured calls is above the minimum number of measured calls.
        assertThat(circuitBreakerMetrics.getNumberOfBufferedCalls()).isEqualTo(10);
        assertThat(circuitBreakerMetrics.getNumberOfFailedCalls()).isEqualTo(6);
        assertThat(circuitBreakerMetrics.getNumberOfSuccessfulCalls()).isEqualTo(4);
        assertThat(circuitBreakerMetrics.getFailureRate()).isEqualTo(60);
        assertThat(Result.hasExceededThresholds(result)).isTrue();

        circuitBreakerMetrics.onSuccess(0, TimeUnit.NANOSECONDS);
        circuitBreakerMetrics.onSuccess(0, TimeUnit.NANOSECONDS);
        result = circuitBreakerMetrics.onSuccess(0, TimeUnit.NANOSECONDS);
        assertThat(result).isEqualTo(CircuitBreakerMetrics.Result.BELOW_THRESHOLDS);
        assertThat(circuitBreakerMetrics.getFailureRate()).isEqualTo(30);


    }

    @Test
    void timeBasedCircuitBreakerOpensAfterTheClockStepsBack() {
        MockClock clock = MockClock.at(2019, 1, 1, 12, 0, 0, ZoneId.of("UTC"));
        CircuitBreaker circuitBreaker = CircuitBreaker.of("test", CircuitBreakerConfig.custom()
            .clock(clock)
            .slidingWindowType(CircuitBreakerConfig.SlidingWindowType.TIME_BASED)
            .slidingWindowSize(10)
            .build());
        for (int i = 0; i < 2000; i++) {
            circuitBreaker.onSuccess(5, TimeUnit.MILLISECONDS);
            clock.advanceByMillis(10);
        }
        assertThat(circuitBreaker.getMetrics().getNumberOfBufferedCalls()).isEqualTo(900);

        clock.advanceByHours(-1);

        assertThat(circuitBreaker.getMetrics().getNumberOfBufferedCalls()).isEqualTo(900);
        assertThat(circuitBreaker.getMetrics().getFailureRate()).isZero();
        int failedCalls = 0;
        while (failedCalls < 1000 && circuitBreaker.tryAcquirePermission()) {
            circuitBreaker.onError(5, TimeUnit.MILLISECONDS, new RuntimeException("down"));
            failedCalls++;
            clock.advanceByMillis(10);
        }

        assertThat(circuitBreaker.getState()).isEqualTo(CircuitBreaker.State.OPEN);
        assertThat(failedCalls).isEqualTo(500);
    }
}
