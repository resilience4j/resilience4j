/*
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

import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import io.github.resilience4j.circuitbreaker.CircuitBreaker.State;
import io.github.resilience4j.circuitbreaker.CircuitBreakerConfig;
import io.github.resilience4j.circuitbreaker.CircuitBreakerConfig.SlidingWindowType;
import io.github.resilience4j.circuitbreaker.CircuitBreakerConfig.TransitionCheckResult;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;
import java.util.stream.Stream;

import static io.github.resilience4j.circuitbreaker.CircuitBreaker.StateTransition.CLOSED_TO_FORCED_OPEN;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.BDDMockito.given;
import static org.mockito.BDDMockito.then;
import static org.mockito.BDDMockito.willReturn;
import static org.mockito.Mockito.mock;

/**
 * A CLOSED state that was replaced after it decided to open must not open the circuit breaker over
 * the newer state. Each test replaces the state on the calling thread, at a point where another
 * thread could also do it, so no timing is involved.
 */
class CircuitBreakerReplacedClosedStateTest {

    static Stream<Arguments> replacements() {
        return Stream.of(
            replacement(CircuitBreaker::transitionToForcedOpenState, State.FORCED_OPEN),
            replacement(CircuitBreaker::transitionToDisabledState, State.DISABLED),
            replacement(CircuitBreaker::transitionToMetricsOnlyState, State.METRICS_ONLY),
            replacement(CircuitBreaker::transitionToClosedState, State.CLOSED),
            replacement(CircuitBreaker::reset, State.CLOSED));
    }

    private static Arguments replacement(Consumer<CircuitBreaker> replace, State expected) {
        return Arguments.of(replace, expected);
    }

    @ParameterizedTest
    @MethodSource("replacements")
    void stateSetWhileTheThresholdsExceededEventIsConsumedStays(Consumer<CircuitBreaker> replace,
                                                                 State expected) {
        CircuitBreaker circuitBreaker = CircuitBreaker.of("testName", twoCallWindow().build());
        circuitBreaker.getEventPublisher().onFailureRateExceeded(event -> replace.accept(circuitBreaker));

        failTwice(circuitBreaker);

        assertThat(circuitBreaker.getState()).isEqualTo(expected);
    }

    @Test
    void stateSetWhileTheOpenStateIsBuiltStaysAndTheUnusedTimerIsCanceled() {
        ScheduledFuture<?> timer = mock(ScheduledFuture.class);
        ScheduledExecutorService scheduler = mock(ScheduledExecutorService.class);
        willReturn(timer).given(scheduler).schedule(any(Runnable.class), anyLong(), any(TimeUnit.class));
        SchedulerFactory schedulerFactory = mock(SchedulerFactory.class);
        given(schedulerFactory.getScheduler()).willReturn(scheduler);
        CircuitBreaker[] holder = new CircuitBreaker[1];
        AtomicBoolean replaced = new AtomicBoolean();
        CircuitBreaker circuitBreaker = new CircuitBreakerStateMachine("testName", twoCallWindow()
            .automaticTransitionFromOpenToHalfOpenEnabled(true)
            .waitIntervalFunctionInOpenState(attempt -> {
                if (replaced.compareAndSet(false, true)) {
                    holder[0].transitionToForcedOpenState();
                }
                return 1000L;
            })
            .build(), schedulerFactory);
        holder[0] = circuitBreaker;
        List<CircuitBreaker.StateTransition> transitions = new ArrayList<>();
        circuitBreaker.getEventPublisher()
            .onStateTransition(event -> transitions.add(event.getStateTransition()));

        failTwice(circuitBreaker);

        assertThat(circuitBreaker.getState()).isEqualTo(State.FORCED_OPEN);
        assertThat(transitions).containsExactly(CLOSED_TO_FORCED_OPEN);
        then(timer).should().cancel(false);
    }

    @ParameterizedTest
    @MethodSource("openResults")
    void stateSetWhileAResultOpensTheCircuitBreakerStays(TransitionCheckResult openResult) {
        CircuitBreaker[] holder = new CircuitBreaker[1];
        AtomicBoolean replaceOnNextReading = new AtomicBoolean();
        Clock clock = new Clock() {
            @Override
            public Instant instant() {
                if (replaceOnNextReading.compareAndSet(true, false)) {
                    holder[0].transitionToForcedOpenState();
                }
                return Instant.parse("2026-01-01T00:00:00Z");
            }

            @Override
            public ZoneId getZone() {
                return ZoneOffset.UTC;
            }

            @Override
            public Clock withZone(ZoneId zone) {
                throw new UnsupportedOperationException();
            }
        };
        CircuitBreaker circuitBreaker = CircuitBreaker.of("testName", CircuitBreakerConfig.custom()
            .clock(clock)
            .transitionOnResult(result -> {
                // the next reading of the clock is the one that builds the OPEN state
                replaceOnNextReading.set(true);
                return openResult;
            })
            .build());
        holder[0] = circuitBreaker;

        circuitBreaker.onResult(0, TimeUnit.NANOSECONDS, "busy");

        assertThat(replaceOnNextReading).isFalse();
        assertThat(circuitBreaker.getState()).isEqualTo(State.FORCED_OPEN);
    }

    static Stream<TransitionCheckResult> openResults() {
        return Stream.of(
            TransitionCheckResult.transitionToOpenAndWaitFor(Duration.ofSeconds(10)),
            TransitionCheckResult.transitionToOpenAndWaitUntil(Instant.parse("2026-01-01T00:00:10Z")));
    }

    private static CircuitBreakerConfig.Builder twoCallWindow() {
        return CircuitBreakerConfig.custom()
            .slidingWindow(2, 2, SlidingWindowType.COUNT_BASED)
            .failureRateThreshold(50);
    }

    private static void failTwice(CircuitBreaker circuitBreaker) {
        circuitBreaker.onError(0, TimeUnit.NANOSECONDS, new RuntimeException());
        circuitBreaker.onError(0, TimeUnit.NANOSECONDS, new RuntimeException());
    }
}
