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

import static io.github.resilience4j.circuitbreaker.CircuitBreaker.State.CLOSED;
import static io.github.resilience4j.circuitbreaker.CircuitBreaker.State.DISABLED;
import static io.github.resilience4j.circuitbreaker.CircuitBreaker.State.FORCED_OPEN;
import static io.github.resilience4j.circuitbreaker.CircuitBreaker.State.HALF_OPEN;
import static io.github.resilience4j.circuitbreaker.CircuitBreaker.State.METRICS_ONLY;
import static io.github.resilience4j.circuitbreaker.CircuitBreaker.State.OPEN;
import static io.github.resilience4j.circuitbreaker.CircuitBreakerConfig.custom;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatNoException;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;

import com.statemachinesystems.mockclock.MockClock;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import io.github.resilience4j.circuitbreaker.CallNotPermittedException;
import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import io.github.resilience4j.circuitbreaker.CircuitBreakerConfig.SlidingWindowType;
import io.github.resilience4j.circuitbreaker.CircuitBreakerConfig;
import io.github.resilience4j.circuitbreaker.IllegalStateTransitionException;
import io.github.resilience4j.circuitbreaker.event.CircuitBreakerOnErrorEvent;
import io.github.resilience4j.circuitbreaker.event.CircuitBreakerOnFailureRateExceededEvent;
import io.github.resilience4j.circuitbreaker.event.CircuitBreakerOnSlowCallRateExceededEvent;
import io.github.resilience4j.circuitbreaker.event.CircuitBreakerOnStateTransitionEvent;
import io.github.resilience4j.circuitbreaker.event.CircuitBreakerOnSuccessEvent;
import io.github.resilience4j.core.EventConsumer;
import io.github.resilience4j.core.IntervalFunction;

class CircuitBreakerStateMachineTest {

    private CircuitBreaker circuitBreaker;
    private MockClock mockClock;
    private EventConsumer<CircuitBreakerOnSuccessEvent> mockOnSuccessEventConsumer;
    private EventConsumer<CircuitBreakerOnErrorEvent> mockOnErrorEventConsumer;
    private EventConsumer<CircuitBreakerOnStateTransitionEvent> mockOnStateTransitionEventConsumer;
    private EventConsumer<CircuitBreakerOnFailureRateExceededEvent> mockOnFailureRateExceededEventConsumer;
    private EventConsumer<CircuitBreakerOnSlowCallRateExceededEvent> mockOnSlowCallRateExceededEventConsumer;

    @BeforeEach
    @SuppressWarnings("unchecked")
    void setUp() {
        mockOnSuccessEventConsumer = (EventConsumer<CircuitBreakerOnSuccessEvent>) mock(EventConsumer.class);
        mockOnErrorEventConsumer = (EventConsumer<CircuitBreakerOnErrorEvent>) mock(EventConsumer.class);
        mockOnStateTransitionEventConsumer = (EventConsumer<CircuitBreakerOnStateTransitionEvent>) mock(EventConsumer.class);
        mockOnFailureRateExceededEventConsumer = (EventConsumer<CircuitBreakerOnFailureRateExceededEvent>) mock(EventConsumer.class);
        mockOnSlowCallRateExceededEventConsumer = (EventConsumer<CircuitBreakerOnSlowCallRateExceededEvent>) mock(EventConsumer.class);
        mockClock = MockClock.at(2019, 1, 1, 12, 0, 0, ZoneId.of("UTC"));
        circuitBreaker = new CircuitBreakerStateMachine("testName", custom()
            .failureRateThreshold(50)
            .permittedNumberOfCallsInHalfOpenState(4)
            .slowCallDurationThreshold(Duration.ofSeconds(4))
            .slowCallRateThreshold(50)
            .maxWaitDurationInHalfOpenState(Duration.ofSeconds(1))
            .slidingWindow(
                20,
                5,
                SlidingWindowType.TIME_BASED,
                CircuitBreakerConfig.SlidingWindowSynchronizationStrategy.SYNCHRONIZED
            )
            .waitDurationInOpenState(Duration.ofSeconds(5))
            .ignoreExceptions(NumberFormatException.class)
            .currentTimestampFunction(clock -> clock.instant().toEpochMilli(), TimeUnit.MILLISECONDS)
            .clock(mockClock)
            .build());
    }

    @Test
    void shouldReturnTheCorrectName() {
        assertThat(circuitBreaker.getName()).isEqualTo("testName");
    }

    @Test
    void shouldThrowCallNotPermittedExceptionWhenStateIsOpen() {
        circuitBreaker.transitionToOpenState();
        assertThatThrownBy(circuitBreaker::acquirePermission)
            .isInstanceOf(CallNotPermittedException.class);
        assertThat(circuitBreaker.getMetrics().getNumberOfNotPermittedCalls()).isOne();
    }

    @Test
    void shouldThrowCallNotPermittedExceptionWhenStateIsForcedOpen() {
        circuitBreaker.transitionToForcedOpenState();
        assertThatThrownBy(circuitBreaker::acquirePermission)
            .isInstanceOf(CallNotPermittedException.class);
        assertThat(circuitBreaker.getMetrics().getNumberOfNotPermittedCalls()).isOne();
    }

    @Test
    void shouldIncreaseCounterOnReleasePermission() {
        circuitBreaker.transitionToOpenState();
        circuitBreaker.transitionToHalfOpenState();
        assertThat(circuitBreaker.tryAcquirePermission()).isTrue();
        assertThat(circuitBreaker.tryAcquirePermission()).isTrue();
        assertThat(circuitBreaker.tryAcquirePermission()).isTrue();
        assertThat(circuitBreaker.tryAcquirePermission()).isTrue();
        assertThat(circuitBreaker.tryAcquirePermission()).isFalse();
        assertThat(circuitBreaker.tryAcquirePermission()).isFalse();

        circuitBreaker.releasePermission();
        assertThat(circuitBreaker.tryAcquirePermission()).isTrue();
    }

    @Test
    void shouldThrowCallNotPermittedExceptionWhenNotFurtherTestCallsArePermitted() {
        circuitBreaker.transitionToOpenState();
        circuitBreaker.transitionToHalfOpenState();
        assertThat(circuitBreaker.tryAcquirePermission()).isTrue();
        assertThat(circuitBreaker.tryAcquirePermission()).isTrue();
        assertThat(circuitBreaker.tryAcquirePermission()).isTrue();
        assertThat(circuitBreaker.tryAcquirePermission()).isTrue();
        assertThatThrownBy(circuitBreaker::acquirePermission)
            .isInstanceOf(CallNotPermittedException.class);
        assertThat(circuitBreaker.getMetrics().getNumberOfNotPermittedCalls()).isOne();
    }

    @Test
    void shouldOnlyPermitFourCallsInHalfOpenState() {
        assertThatMetricsAreReset();
        circuitBreaker.transitionToOpenState();
        circuitBreaker.transitionToHalfOpenState();
        assertThat(circuitBreaker.getState()).isEqualTo(CircuitBreaker.State.HALF_OPEN);
        assertThat(circuitBreaker.tryAcquirePermission()).isTrue();
        assertThat(circuitBreaker.tryAcquirePermission()).isTrue();
        assertThat(circuitBreaker.tryAcquirePermission()).isTrue();
        assertThat(circuitBreaker.tryAcquirePermission()).isTrue();
        assertThat(circuitBreaker.tryAcquirePermission()).isFalse();
        assertThat(circuitBreaker.tryAcquirePermission()).isFalse();
        circuitBreaker.transitionToOpenState();
        circuitBreaker.transitionToHalfOpenState();
        assertThat(circuitBreaker.tryAcquirePermission()).isTrue();
        assertThat(circuitBreaker.tryAcquirePermission()).isTrue();
        assertThat(circuitBreaker.tryAcquirePermission()).isTrue();
        assertThat(circuitBreaker.tryAcquirePermission()).isTrue();
        assertThat(circuitBreaker.tryAcquirePermission()).isFalse();
        assertThat(circuitBreaker.tryAcquirePermission()).isFalse();
    }


    @Test
    void shouldOpenAfterFailureRateThresholdExceeded2() {
        circuitBreaker.onSuccess(0, TimeUnit.NANOSECONDS);

        mockClock.advanceBySeconds(1);

        circuitBreaker.onSuccess(0, TimeUnit.NANOSECONDS);

        mockClock.advanceBySeconds(1);

        circuitBreaker.onSuccess(0, TimeUnit.NANOSECONDS);

        mockClock.advanceBySeconds(1);

        circuitBreaker.onError(0, TimeUnit.NANOSECONDS, new RuntimeException());

        mockClock.advanceBySeconds(1);

        circuitBreaker.onError(0, TimeUnit.NANOSECONDS, new RuntimeException());

        assertThat(circuitBreaker.getState()).isEqualTo(CircuitBreaker.State.CLOSED);

        mockClock.advanceBySeconds(1);

        assertThat(circuitBreaker.getState()).isEqualTo(CircuitBreaker.State.CLOSED);

        circuitBreaker.onError(0, TimeUnit.NANOSECONDS, new RuntimeException());

        assertThat(circuitBreaker.getState()).isEqualTo(CircuitBreaker.State.OPEN);
    }

    @Test
    void shouldOpenAfterFailureRateThresholdExceeded() {
        // A ring buffer with size 5 is used in closed state
        // Initially the CircuitBreaker is closed
        assertThat(circuitBreaker.tryAcquirePermission()).isTrue();
        assertThat(circuitBreaker.getState()).isEqualTo(CircuitBreaker.State.CLOSED);
        assertThatMetricsAreReset();
        circuitBreaker.getEventPublisher().onFailureRateExceeded(mockOnFailureRateExceededEventConsumer);

        // Call 1 is a failure
        assertThat(circuitBreaker.tryAcquirePermission()).isTrue();
        circuitBreaker.onError(0, TimeUnit.NANOSECONDS,
            new RuntimeException()); // Should create a CircuitBreakerOnErrorEvent
        assertThat(circuitBreaker.getState()).isEqualTo(CircuitBreaker.State.CLOSED);
        assertCircuitBreakerMetricsEqualTo(-1f, 0, 1, 1, 0L);

        // Call 2 is a failure
        assertThat(circuitBreaker.tryAcquirePermission()).isTrue();
        circuitBreaker.onError(0, TimeUnit.NANOSECONDS,
            new RuntimeException()); // Should create a CircuitBreakerOnErrorEvent
        assertThat(circuitBreaker.getState()).isEqualTo(CircuitBreaker.State.CLOSED);
        assertCircuitBreakerMetricsEqualTo(-1f, 0, 2, 2, 0L);

        // Call 3 is a failure
        assertThat(circuitBreaker.tryAcquirePermission()).isTrue();
        circuitBreaker.onError(0, TimeUnit.NANOSECONDS,
            new RuntimeException()); // Should create a CircuitBreakerOnErrorEvent
        assertThat(circuitBreaker.getState()).isEqualTo(CircuitBreaker.State.CLOSED);
        assertCircuitBreakerMetricsEqualTo(-1f, 0, 3, 3, 0L);

        // Call 4 is a success
        assertThat(circuitBreaker.tryAcquirePermission()).isTrue();
        circuitBreaker
            .onSuccess(0, TimeUnit.NANOSECONDS); // Should create a CircuitBreakerOnSuccessEvent
        assertThat(circuitBreaker.getState()).isEqualTo(CircuitBreaker.State.CLOSED);
        assertCircuitBreakerMetricsEqualTo(-1f, 1, 4, 3, 0L);

        // Call 5 is a success
        circuitBreaker
            .onSuccess(0, TimeUnit.NANOSECONDS); // Should create a CircuitBreakerOnSuccessEvent

        // The ring buffer is filled and the failure rate is above 50%
        assertThat(circuitBreaker.getState()).isEqualTo(
            CircuitBreaker.State.OPEN); // Should create a CircuitBreakerOnStateTransitionEvent (6)
        assertThat(circuitBreaker.getMetrics().getNumberOfBufferedCalls()).isEqualTo(5);
        assertThat(circuitBreaker.getMetrics().getNumberOfFailedCalls()).isEqualTo(3);
        assertThat(circuitBreaker.getMetrics().getFailureRate()).isEqualTo(60.0f);
        assertCircuitBreakerMetricsEqualTo(60.0f, 2, 5, 3, 0L);
        verify(mockOnFailureRateExceededEventConsumer).consumeEvent(any(CircuitBreakerOnFailureRateExceededEvent.class));

        // Call to tryAcquirePermission records a notPermittedCall
        assertThat(circuitBreaker.tryAcquirePermission()).isFalse();
        assertCircuitBreakerMetricsEqualTo(60.0f, 2, 5, 3, 1L);
    }

    @Test
    void shouldOpenAfterSlowCallRateThresholdExceeded() {
        // A ring buffer with size 5 is used in closed state
        // Initially the CircuitBreaker is closed
        assertThat(circuitBreaker.getState()).isEqualTo(CircuitBreaker.State.CLOSED);
        assertThatMetricsAreReset();

        // Call 1 is slow
        assertThat(circuitBreaker.tryAcquirePermission()).isTrue();
        circuitBreaker.onError(5, TimeUnit.SECONDS,
            new RuntimeException()); // Should create a CircuitBreakerOnErrorEvent
        assertThat(circuitBreaker.getState()).isEqualTo(CircuitBreaker.State.CLOSED);

        // Call 2 is slow
        assertThat(circuitBreaker.tryAcquirePermission()).isTrue();
        circuitBreaker.onSuccess(5, TimeUnit.SECONDS); // Should create a CircuitBreakerOnErrorEvent
        assertThat(circuitBreaker.getState()).isEqualTo(CircuitBreaker.State.CLOSED);

        // Call 3 is fast
        assertThat(circuitBreaker.tryAcquirePermission()).isTrue();
        circuitBreaker.onError(100, TimeUnit.MILLISECONDS,
            new RuntimeException()); // Should create a CircuitBreakerOnErrorEvent
        assertThat(circuitBreaker.getState()).isEqualTo(CircuitBreaker.State.CLOSED);

        // Call 4 is fast
        assertThat(circuitBreaker.tryAcquirePermission()).isTrue();
        circuitBreaker
            .onSuccess(100, TimeUnit.MILLISECONDS); // Should create a CircuitBreakerOnSuccessEvent
        assertThat(circuitBreaker.getState()).isEqualTo(CircuitBreaker.State.CLOSED);

        // Call 5 is slow
        circuitBreaker
            .onSuccess(5, TimeUnit.SECONDS); // Should create a CircuitBreakerOnSuccessEvent

        // The ring buffer is filled and the slow call rate is above 50%
        assertThat(circuitBreaker.getState()).isEqualTo(
            CircuitBreaker.State.OPEN); // Should create a CircuitBreakerOnStateTransitionEvent (6)
        assertThat(circuitBreaker.getMetrics().getNumberOfBufferedCalls()).isEqualTo(5);
        assertThat(circuitBreaker.getMetrics().getNumberOfSlowCalls()).isEqualTo(3);
        assertThat(circuitBreaker.getMetrics().getSlowCallRate()).isEqualTo(60.0f);

    }

    @Test
    void shouldOpenAfterSlowCallRateThresholdExceededUsingMockClock() {
        // A ring buffer with size 5 is used in closed state
        // Initially the CircuitBreaker is closed
        assertThat(circuitBreaker.getState()).isEqualTo(CircuitBreaker.State.CLOSED);
        assertThatMetricsAreReset();
        Consumer<Integer> consumer = circuitBreaker.decorateConsumer(mockClock::advanceBySeconds);
        // Call 1 is slow
        consumer.accept(5);
        assertThat(circuitBreaker.getMetrics().getNumberOfBufferedCalls()).isOne();
        assertThat(circuitBreaker.getMetrics().getNumberOfSlowCalls()).isOne();
        assertThat(circuitBreaker.getState()).isEqualTo(CircuitBreaker.State.CLOSED);

        // Call 2 is slow
        consumer.accept(5);
        assertThat(circuitBreaker.getMetrics().getNumberOfBufferedCalls()).isEqualTo(2);
        assertThat(circuitBreaker.getMetrics().getNumberOfSlowCalls()).isEqualTo(2);
        assertThat(circuitBreaker.getState()).isEqualTo(CircuitBreaker.State.CLOSED);

        // Call 3 is fast
        consumer.accept(1);
        assertThat(circuitBreaker.getMetrics().getNumberOfBufferedCalls()).isEqualTo(3);
        assertThat(circuitBreaker.getMetrics().getNumberOfSlowCalls()).isEqualTo(2);
        assertThat(circuitBreaker.getState()).isEqualTo(CircuitBreaker.State.CLOSED);

        // Call 4 is fast
        consumer.accept(1);
        assertThat(circuitBreaker.getMetrics().getNumberOfBufferedCalls()).isEqualTo(4);
        assertThat(circuitBreaker.getMetrics().getNumberOfSlowCalls()).isEqualTo(2);
        assertThat(circuitBreaker.getState()).isEqualTo(CircuitBreaker.State.CLOSED);

        // Call 5 is slow
        consumer.accept(5);
        // The ring buffer is filled and the slow call rate is above 50%
        assertThat(circuitBreaker.getState()).isEqualTo(
            CircuitBreaker.State.OPEN); // Should create a CircuitBreakerOnStateTransitionEvent (6)
        assertThat(circuitBreaker.getMetrics().getNumberOfBufferedCalls()).isEqualTo(5);
        assertThat(circuitBreaker.getMetrics().getNumberOfSlowCalls()).isEqualTo(3);
        assertThat(circuitBreaker.getMetrics().getSlowCallRate()).isEqualTo(60.0f);
    }

    @Test
    void shouldTransitionToHalfOpenAfterWaitDuration() {
        // Initially the CircuitBreaker is open
        circuitBreaker.transitionToOpenState();
        assertThatMetricsAreReset();

        assertThat(circuitBreaker.getState()).isEqualTo(CircuitBreaker.State.OPEN);
        assertThat(circuitBreaker.tryAcquirePermission())
            .isFalse(); // Should create a CircuitBreakerOnCallNotPermittedEvent

        mockClock.advanceBySeconds(3);

        // The CircuitBreaker is still open, because the wait duration of 5 seconds is not elapsed.
        assertThat(circuitBreaker.getState()).isEqualTo(CircuitBreaker.State.OPEN);
        assertThat(circuitBreaker.tryAcquirePermission())
            .isFalse(); // Should create a CircuitBreakerOnCallNotPermittedEvent

        assertCircuitBreakerMetricsEqualTo(-1f, 0, 0, 0, 2L);

        mockClock.advanceBySeconds(3);

        // The CircuitBreaker switches to half open, because the wait duration of 5 seconds is elapsed.
        assertThat(circuitBreaker.tryAcquirePermission()).isTrue();
        assertThat(circuitBreaker.getState()).isEqualTo(
            CircuitBreaker.State.HALF_OPEN); // Should create a CircuitBreakerOnStateTransitionEvent (9)
        // Metrics are reset
        assertCircuitBreakerMetricsEqualTo(-1f, 0, 0, 0, 0L);
    }

    @Test
    void shouldWaitAtMostTheWaitDurationWhenTheClockStepsBackInOpenState() {
        circuitBreaker.transitionToOpenState();
        assertThat(circuitBreaker.tryAcquirePermission()).isFalse();

        mockClock.advanceByHours(-1);

        // The wait of 5 seconds restarts at the new time instead of lasting the hour of the step.
        assertThat(circuitBreaker.tryAcquirePermission()).isFalse();
        mockClock.advanceByMillis(4999);
        assertThat(circuitBreaker.tryAcquirePermission()).isFalse();
        assertThat(circuitBreaker.getState()).isEqualTo(CircuitBreaker.State.OPEN);
        mockClock.advanceByMillis(2);
        assertThat(circuitBreaker.tryAcquirePermission()).isTrue();
        assertThat(circuitBreaker.getState()).isEqualTo(CircuitBreaker.State.HALF_OPEN);
    }

    @Test
    void shouldWaitAtMostTheIntervalFunctionsWaitWhenTheClockStepsBackInOpenState() {
        CircuitBreaker intervalCircuitBreaker = new CircuitBreakerStateMachine("interval", custom()
            .waitIntervalFunctionInOpenState(IntervalFunction.ofExponentialBackoff(Duration.ofSeconds(7), 2))
            .clock(mockClock)
            .build());
        intervalCircuitBreaker.transitionToOpenState();

        mockClock.advanceByHours(-1);

        // The first attempt's wait of 7 seconds restarts at the new time instead of lasting the hour of the step.
        assertThat(intervalCircuitBreaker.tryAcquirePermission()).isFalse();
        mockClock.advanceByMillis(6999);
        assertThat(intervalCircuitBreaker.tryAcquirePermission()).isFalse();
        mockClock.advanceByMillis(2);
        assertThat(intervalCircuitBreaker.tryAcquirePermission()).isTrue();
        assertThat(intervalCircuitBreaker.getState()).isEqualTo(CircuitBreaker.State.HALF_OPEN);
    }

    @Test
    void shouldWaitUntilTheRequestedInstantWhenTheClockStepsBackInOpenState() {
        Instant waitUntil = mockClock.instant().plus(Duration.ofMinutes(10));
        circuitBreaker.transitionToOpenStateUntil(waitUntil);
        mockClock.advanceBy(Duration.ofMinutes(-5));

        // A wait given as an instant ends at that instant on the breaker's clock, as before.
        assertThat(circuitBreaker.tryAcquirePermission()).isFalse();
        mockClock.advanceBy(Duration.ofMinutes(10).plusSeconds(1));
        assertThat(circuitBreaker.tryAcquirePermission()).isFalse();
        mockClock.advanceBy(Duration.ofMinutes(5).minusSeconds(1));
        assertThat(mockClock.instant()).isEqualTo(waitUntil);
        assertThat(circuitBreaker.tryAcquirePermission()).isFalse();
        mockClock.advanceByMillis(1);
        assertThat(circuitBreaker.tryAcquirePermission()).isTrue();
        assertThat(circuitBreaker.getState()).isEqualTo(CircuitBreaker.State.HALF_OPEN);
    }

    @Test
    void shouldNotEndAWaitGivenAsAnInstantEarlyWhenTheClockHasNotStepped() {
        Instant waitUntil = mockClock.instant().plusSeconds(10).plusNanos(500_000);
        circuitBreaker.transitionToOpenStateUntil(waitUntil);

        assertThat(circuitBreaker.tryAcquirePermission()).isFalse();
        mockClock.advanceBy(Duration.ofSeconds(10).plusNanos(300_000));
        assertThat(circuitBreaker.tryAcquirePermission()).isFalse();
        mockClock.advanceBy(Duration.ofNanos(300_000));
        assertThat(circuitBreaker.tryAcquirePermission()).isTrue();
    }

    @Test
    void shouldNotLetAClockReadingFromBeforeAnotherThreadsStepBackEndTheWait() throws Exception {
        Instant opening = Instant.parse("2019-01-01T12:00:00Z");
        SettableClock clock = new SettableClock(opening);
        CircuitBreaker stepCircuitBreaker = new CircuitBreakerStateMachine("step", custom()
            .waitDurationInOpenState(Duration.ofSeconds(5))
            .clock(clock)
            .build());
        stepCircuitBreaker.transitionToOpenState();

        // The first thread reads the clock 1 second back and is held before it can use the reading.
        clock.set(opening.minusSeconds(1));
        CountDownLatch read = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        clock.holdNextReading(read, release);
        CompletableFuture<Boolean> first = CompletableFuture.supplyAsync(stepCircuitBreaker::tryAcquirePermission);
        try {
            assertThat(read.await(10, TimeUnit.SECONDS)).isTrue();

            // Meanwhile the clock steps back an hour and a second thread moves the end of the wait earlier.
            clock.set(opening.minus(Duration.ofHours(1)));
            assertThat(stepCircuitBreaker.tryAcquirePermission()).isFalse();
        } finally {
            release.countDown();
        }

        // The first reading was before the end it was read against, so that call is refused too.
        assertThat(first.get(10, TimeUnit.SECONDS)).isFalse();
        assertThat(stepCircuitBreaker.getState()).isEqualTo(CircuitBreaker.State.OPEN);
    }

    @Test
    void shouldKeepTheEarlierEndOfTheWaitWhenAStaleReadingIsUsedAfterAnotherThreadsStepBack() throws Exception {
        Instant opening = Instant.parse("2019-01-01T12:00:00Z");
        SettableClock clock = new SettableClock(opening);
        CircuitBreaker stepCircuitBreaker = new CircuitBreakerStateMachine("step", custom()
            .waitDurationInOpenState(Duration.ofSeconds(5))
            .clock(clock)
            .build());
        stepCircuitBreaker.transitionToOpenState();

        // The first thread reads the clock 1 second back and is held before it can use the reading.
        clock.set(opening.minusSeconds(1));
        CountDownLatch read = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        clock.holdNextReading(read, release);
        CompletableFuture<Boolean> first = CompletableFuture.supplyAsync(stepCircuitBreaker::tryAcquirePermission);
        try {
            assertThat(read.await(10, TimeUnit.SECONDS)).isTrue();

            // Meanwhile the clock steps back an hour and a second thread moves the end of the wait to 11:00:05.
            clock.set(opening.minus(Duration.ofHours(1)));
            assertThat(stepCircuitBreaker.tryAcquirePermission()).isFalse();
        } finally {
            release.countDown();
        }
        // The first thread, released, offers the later end 12:00:04 from its reading of 11:59:59.
        assertThat(first.get(10, TimeUnit.SECONDS)).isFalse();

        // The earlier end, 11:00:05, is the one kept.
        clock.set(opening.minus(Duration.ofHours(1)).plusMillis(5001));
        assertThat(stepCircuitBreaker.tryAcquirePermission()).isTrue();
        assertThat(stepCircuitBreaker.getState()).isEqualTo(CircuitBreaker.State.HALF_OPEN);
    }

    @Test
    void shouldRefuseWithoutOverflowWhenTheWaitEndsNearTheLastInstant() {
        SettableClock clock = new SettableClock(Instant.MAX.minusSeconds(6));
        CircuitBreaker edgeCircuitBreaker = new CircuitBreakerStateMachine("edge", custom()
            .waitDurationInOpenState(Duration.ofSeconds(5))
            .clock(clock)
            .build());
        edgeCircuitBreaker.transitionToOpenState();

        clock.set(Instant.MAX.minusSeconds(4));

        assertThat(edgeCircuitBreaker.tryAcquirePermission()).isFalse();
        assertThat(edgeCircuitBreaker.getState()).isEqualTo(CircuitBreaker.State.OPEN);
    }

    @Test
    void shouldRefuseWithoutUnderflowWhenANegativeWaitEndsAtTheFirstInstant() {
        SettableClock clock = new SettableClock(Instant.MIN.plusMillis(1));
        CircuitBreaker edgeCircuitBreaker = new CircuitBreakerStateMachine("negative", custom()
            .clock(clock)
            .build());
        edgeCircuitBreaker.transitionToOpenStateFor(Duration.ofMillis(-1));

        clock.set(Instant.MIN);

        // The wait ends at Instant.MIN; a reading equal to the end is refused, as before, with no DateTimeException.
        assertThat(edgeCircuitBreaker.tryAcquirePermission()).isFalse();
        assertThat(edgeCircuitBreaker.tryAcquirePermission()).isFalse();
        assertThat(edgeCircuitBreaker.getState()).isEqualTo(CircuitBreaker.State.OPEN);
    }

    @Test
    void shouldTransitionToHalfOpenAfterPassedWaitDuration() {
        // Initially the CircuitBreaker is open
        circuitBreaker.transitionToOpenStateFor(Duration.ofHours(2));
        assertThatMetricsAreReset();

        assertThat(circuitBreaker.getState()).isEqualTo(CircuitBreaker.State.OPEN);
        assertThat(circuitBreaker.tryAcquirePermission())
            .isFalse(); // Should create a CircuitBreakerOnCallNotPermittedEvent

        mockClock.advanceByHours(1);

        // The CircuitBreaker is still open, because the wait duration of 2 hours is not elapsed.
        assertThat(circuitBreaker.getState()).isEqualTo(CircuitBreaker.State.OPEN);
        assertThat(circuitBreaker.tryAcquirePermission())
            .isFalse(); // Should create a CircuitBreakerOnCallNotPermittedEvent

        assertCircuitBreakerMetricsEqualTo(-1f, 0, 0, 0, 2L);

        mockClock.advanceByHours(1);
        mockClock.advanceBySeconds(1);

        // The CircuitBreaker switches to half open, because the wait duration of 2 hours is elapsed.
        assertThat(circuitBreaker.tryAcquirePermission()).isTrue();
        assertThat(circuitBreaker.getState()).isEqualTo(
            CircuitBreaker.State.HALF_OPEN); // Should create a CircuitBreakerOnStateTransitionEvent (9)
        // Metrics are reset
        assertCircuitBreakerMetricsEqualTo(-1f, 0, 0, 0, 0L);
    }

    @Test
    void shouldTransitionToHalfOpenAfterPassedWaitUntil() {
        // Initially the CircuitBreaker is open
        Instant waitUntil = mockClock.instant().plus(30, ChronoUnit.MINUTES);
        circuitBreaker.transitionToOpenStateUntil(waitUntil);
        assertThatMetricsAreReset();

        assertThat(circuitBreaker.getState()).isEqualTo(CircuitBreaker.State.OPEN);
        assertThat(circuitBreaker.tryAcquirePermission())
            .isFalse(); // Should create a CircuitBreakerOnCallNotPermittedEvent

        mockClock.advanceByMinutes(15);

        // The CircuitBreaker is still open, because we did not pass the given point in time
        assertThat(circuitBreaker.getState()).isEqualTo(CircuitBreaker.State.OPEN);
        assertThat(circuitBreaker.tryAcquirePermission())
            .isFalse(); // Should create a CircuitBreakerOnCallNotPermittedEvent

        assertCircuitBreakerMetricsEqualTo(-1f, 0, 0, 0, 2L);

        mockClock.set(waitUntil);
        mockClock.advanceBySeconds(1);

        // The CircuitBreaker switches to half open, because we passed the given point in time
        assertThat(circuitBreaker.tryAcquirePermission()).isTrue();
        assertThat(circuitBreaker.getState()).isEqualTo(
            CircuitBreaker.State.HALF_OPEN); // Should create a CircuitBreakerOnStateTransitionEvent (9)
        // Metrics are reset
        assertCircuitBreakerMetricsEqualTo(-1f, 0, 0, 0, 0L);
    }

    @Test
    void shouldTransitionToHalfOpenAfterWaitInterval() {
        CircuitBreaker intervalCircuitBreaker = new CircuitBreakerStateMachine("testName",
            CircuitBreakerConfig.custom()
                .failureRateThreshold(50)
                .slidingWindowSize(5)
                .permittedNumberOfCallsInHalfOpenState(4)
                .waitIntervalFunctionInOpenState(IntervalFunction.ofExponentialBackoff(5000L))
                .recordException(error -> !(error instanceof NumberFormatException))
                .clock(mockClock)
                .build());

        // Initially the CircuitBreaker is open
        intervalCircuitBreaker.transitionToOpenState();
        assertThatMetricsAreReset();

        assertThat(intervalCircuitBreaker.getState()).isEqualTo(CircuitBreaker.State.OPEN);
        assertThat(intervalCircuitBreaker.tryAcquirePermission())
            .isFalse(); // Should create a CircuitBreakerOnCallNotPermittedEvent

        mockClock.advanceBySeconds(3);

        // The CircuitBreaker is still open, because the wait duration of 5 seconds is not elapsed.
        assertThat(intervalCircuitBreaker.getState()).isEqualTo(CircuitBreaker.State.OPEN);
        assertThat(intervalCircuitBreaker.tryAcquirePermission())
            .isFalse(); // Should create a CircuitBreakerOnCallNotPermittedEvent

        assertCircuitBreakerMetricsEqualTo(intervalCircuitBreaker, -1f, 0, 0, 0, 2L);

        mockClock.advanceBySeconds(3);

        // The CircuitBreaker switches to half open, because the wait duration of 5 seconds is elapsed.
        assertThat(intervalCircuitBreaker.tryAcquirePermission()).isTrue();
        assertThat(intervalCircuitBreaker.getState()).isEqualTo(
            CircuitBreaker.State.HALF_OPEN); // Should create a CircuitBreakerOnStateTransitionEvent (9)
        // Metrics are reset
        assertCircuitBreakerMetricsEqualTo(intervalCircuitBreaker, -1f, 0, 0, 0, 0L);

        intervalCircuitBreaker.transitionToOpenState();
        mockClock.advanceBySeconds(6);
        // The CircuitBreaker is still open, because the new wait duration of 7.5 seconds is not elapsed.
        assertThat(intervalCircuitBreaker.getState()).isEqualTo(CircuitBreaker.State.OPEN);
        assertThat(intervalCircuitBreaker.tryAcquirePermission())
            .isFalse(); // Should create a CircuitBreakerOnCallNotPermittedEvent

        mockClock.advanceBySeconds(5);
        // The CircuitBreaker switches to half open, because the new wait duration of 10 seconds is elapsed.
        assertThat(intervalCircuitBreaker.tryAcquirePermission()).isTrue();
        assertThat(intervalCircuitBreaker.getState()).isEqualTo(
            CircuitBreaker.State.HALF_OPEN); // Should create a CircuitBreakerOnStateTransitionEvent (9)
        // Metrics are reset
        assertCircuitBreakerMetricsEqualTo(intervalCircuitBreaker, -1f, 0, 0, 0, 0L);
    }

    @Test
    void shouldTransitionBackToOpenStateWhenFailureRateIsAboveThreshold() {
        // Initially the CircuitBreaker is half_open
        circuitBreaker.transitionToOpenState();
        circuitBreaker.transitionToHalfOpenState();
        assertThat(circuitBreaker.getState()).isEqualTo(CircuitBreaker.State.HALF_OPEN);
        assertCircuitBreakerMetricsEqualTo(-1f, 0, 0, 0, 0L);

        // A ring buffer with size 3 is used in half open state
        // Call 1 is a failure
        assertThat(circuitBreaker.tryAcquirePermission()).isTrue();
        circuitBreaker.onError(0, TimeUnit.NANOSECONDS,
            new RuntimeException()); // Should create a CircuitBreakerOnErrorEvent

        // Call 2 is a failure
        assertThat(circuitBreaker.tryAcquirePermission()).isTrue();
        circuitBreaker.onError(0, TimeUnit.NANOSECONDS,
            new RuntimeException()); // Should create a CircuitBreakerOnErrorEvent
        // Call 3 is a success
        assertThat(circuitBreaker.tryAcquirePermission()).isTrue();
        circuitBreaker.onSuccess(0,
            TimeUnit.NANOSECONDS); // Should create a CircuitBreakerOnSuccessEvent (12)
        // Call 2 is a failure
        assertThat(circuitBreaker.tryAcquirePermission()).isTrue();
        circuitBreaker.onError(0, TimeUnit.NANOSECONDS,
            new RuntimeException()); // Should create a CircuitBreakerOnErrorEvent

        // The ring buffer is filled and the failure rate is above 50%
        // The state machine transitions back to OPEN state
        assertThat(circuitBreaker.getState()).isEqualTo(
            CircuitBreaker.State.OPEN); // Should create a CircuitBreakerOnStateTransitionEvent (13)
        assertCircuitBreakerMetricsEqualTo(75f, 1, 4, 3, 0L);
    }

    @Test
    void shouldTransitionBackToOpenStateWhenSlowCallRateIsAboveThreshold() {
        // Initially the CircuitBreaker is half_open
        circuitBreaker.transitionToOpenState();
        circuitBreaker.transitionToHalfOpenState();
        assertThat(circuitBreaker.getState()).isEqualTo(CircuitBreaker.State.HALF_OPEN);

        // Call 1 is slow
        assertThat(circuitBreaker.tryAcquirePermission()).isTrue();
        circuitBreaker.onSuccess(5, TimeUnit.SECONDS);

        // Call 2 is slow
        assertThat(circuitBreaker.tryAcquirePermission()).isTrue();
        circuitBreaker.onSuccess(5, TimeUnit.SECONDS);

        // Call 3 is slow
        assertThat(circuitBreaker.tryAcquirePermission()).isTrue();
        circuitBreaker.onSuccess(5, TimeUnit.SECONDS);

        // Call 4 is fast
        assertThat(circuitBreaker.tryAcquirePermission()).isTrue();
        circuitBreaker.onSuccess(1, TimeUnit.SECONDS);

        // The failure rate is blow 50%, but slow call rate is above 50%
        // The state machine transitions back to OPEN state
        assertThat(circuitBreaker.getState()).isEqualTo(CircuitBreaker.State.OPEN);
        assertThat(circuitBreaker.getMetrics().getNumberOfSlowCalls()).isEqualTo(3);
        assertThat(circuitBreaker.getMetrics().getSlowCallRate()).isEqualTo(75.0f);
        assertThat(circuitBreaker.getMetrics().getFailureRate()).isZero();
    }


    @Test
    void shouldTransitionBackToClosedStateWhenFailureIsBelowThreshold() {
        // Initially the CircuitBreaker is half_open
        circuitBreaker.transitionToOpenState();
        circuitBreaker.transitionToHalfOpenState();
        assertThat(circuitBreaker.getState()).isEqualTo(CircuitBreaker.State.HALF_OPEN);
        assertCircuitBreakerMetricsEqualTo(-1f, 0, 0, 0, 0L);

        // Call 1 is a failure
        assertThat(circuitBreaker.tryAcquirePermission()).isTrue();
        circuitBreaker.onError(0, TimeUnit.NANOSECONDS,
            new RuntimeException()); // Should create a CircuitBreakerOnErrorEvent

        // Call 2 is a success
        assertThat(circuitBreaker.tryAcquirePermission()).isTrue();
        circuitBreaker
            .onSuccess(0, TimeUnit.NANOSECONDS); // Should create a CircuitBreakerOnSuccessEvent

        // Call 3 is a success
        assertThat(circuitBreaker.tryAcquirePermission()).isTrue();
        circuitBreaker
            .onSuccess(0, TimeUnit.NANOSECONDS); // Should create a CircuitBreakerOnSuccessEvent

        // Call 4 is a success
        assertThat(circuitBreaker.tryAcquirePermission()).isTrue();
        circuitBreaker
            .onSuccess(0, TimeUnit.NANOSECONDS); // Should create a CircuitBreakerOnSuccessEvent

        // The ring buffer is filled and the failure rate is below 50%
        // The state machine transitions back to CLOSED state
        assertThat(circuitBreaker.tryAcquirePermission()).isTrue();
        assertThat(circuitBreaker.getState()).isEqualTo(
            CircuitBreaker.State.CLOSED); // Should create a CircuitBreakerOnStateTransitionEvent
        assertCircuitBreakerMetricsEqualTo(-1f, 0, 0, 0, 0L);

        // // Call 5 is a success and fills the buffer in closed state
        assertThat(circuitBreaker.tryAcquirePermission()).isTrue();
        circuitBreaker
            .onSuccess(0, TimeUnit.NANOSECONDS); // Should create a CircuitBreakerOnSuccessEvent
        assertCircuitBreakerMetricsEqualTo(-1f, 1, 1, 0, 0L);

    }

    @Test
    void shouldResetMetrics() {
        assertThat(circuitBreaker.getState()).isEqualTo(
            CircuitBreaker.State.CLOSED); // Should create a CircuitBreakerOnStateTransitionEvent (21)
        assertThatMetricsAreReset();

        circuitBreaker.onSuccess(0, TimeUnit.NANOSECONDS);
        circuitBreaker.onError(0, TimeUnit.NANOSECONDS, new RuntimeException());

        assertCircuitBreakerMetricsEqualTo(-1f, 1, 2, 1, 0L);

        circuitBreaker.reset(); // Should create a CircuitBreakerOnResetEvent (20)
        assertThatMetricsAreReset();

    }

    @Test
    void shouldDisableCircuitBreaker() {
        circuitBreaker
            .transitionToDisabledState(); // Should create a CircuitBreakerOnStateTransitionEvent

        assertThat(circuitBreaker.getState()).isEqualTo(
            CircuitBreaker.State.DISABLED); // Should create a CircuitBreakerOnStateTransitionEvent (21)
        assertThatMetricsAreReset();

        assertThat(circuitBreaker.tryAcquirePermission()).isTrue();
        circuitBreaker
            .onSuccess(0, TimeUnit.NANOSECONDS); // Should not create a CircuitBreakerOnSuccessEvent

        assertThat(circuitBreaker.tryAcquirePermission()).isTrue();
        circuitBreaker.onError(0, TimeUnit.NANOSECONDS,
            new RuntimeException()); // Should not create a CircuitBreakerOnErrorEvent

        assertThat(circuitBreaker.tryAcquirePermission()).isTrue();
        circuitBreaker.onError(0, TimeUnit.NANOSECONDS,
            new RuntimeException()); // Should not create a CircuitBreakerOnErrorEvent

        assertThat(circuitBreaker.tryAcquirePermission()).isTrue();
        circuitBreaker.onError(0, TimeUnit.NANOSECONDS,
            new RuntimeException()); // Should not create a CircuitBreakerOnErrorEvent

        circuitBreaker.acquirePermission();
        circuitBreaker.onError(0, TimeUnit.NANOSECONDS,
            new RuntimeException()); // Should not create a CircuitBreakerOnErrorEvent

        assertThatMetricsAreReset();
    }

    @Test
    void shouldForceOpenCircuitBreaker() {
        circuitBreaker
            .transitionToForcedOpenState(); // Should create a CircuitBreakerOnStateTransitionEvent

        assertThat(circuitBreaker.getState()).isEqualTo(
            FORCED_OPEN); // Should create a CircuitBreakerOnStateTransitionEvent

        assertThat(circuitBreaker.tryAcquirePermission()).isFalse();

        mockClock.advanceBySeconds(6);

        assertThat(circuitBreaker.tryAcquirePermission()).isFalse();

        // The CircuitBreaker should not transition to half open, even if the wait duration of 5 seconds is elapsed.

        assertThat(circuitBreaker.getState()).isEqualTo(
            FORCED_OPEN); // Should create a CircuitBreakerOnStateTransitionEvent
        assertCircuitBreakerMetricsEqualTo(-1f, 0, 0, 0, 2L);
    }

    @Test
    void shouldReleasePermissionWhenExceptionIgnored() {
        circuitBreaker.transitionToOpenState();
        circuitBreaker.transitionToHalfOpenState();
        assertThat(circuitBreaker.getState()).isEqualTo(CircuitBreaker.State.HALF_OPEN);

        assertThat(circuitBreaker.tryAcquirePermission()).isTrue();
        circuitBreaker.onSuccess(0, TimeUnit.NANOSECONDS);
        assertThat(circuitBreaker.getState()).isEqualTo(CircuitBreaker.State.HALF_OPEN);
        assertCircuitBreakerMetricsEqualTo(-1f, 1, 1, 0, 0L);

        assertThat(circuitBreaker.tryAcquirePermission()).isTrue();
        circuitBreaker.onSuccess(0, TimeUnit.NANOSECONDS);
        assertThat(circuitBreaker.getState()).isEqualTo(CircuitBreaker.State.HALF_OPEN);
        assertCircuitBreakerMetricsEqualTo(-1f, 2, 2, 0, 0L);

        assertThat(circuitBreaker.tryAcquirePermission()).isTrue();
        circuitBreaker.onSuccess(0, TimeUnit.NANOSECONDS); //
        assertThat(circuitBreaker.getState()).isEqualTo(CircuitBreaker.State.HALF_OPEN);
        assertCircuitBreakerMetricsEqualTo(-1f, 3, 3, 0, 0L);

        assertThat(circuitBreaker.tryAcquirePermission()).isTrue();
        // Should ignore NumberFormatException and release permission
        circuitBreaker.onError(0, TimeUnit.NANOSECONDS, new NumberFormatException());
        assertThat(circuitBreaker.getState()).isEqualTo(CircuitBreaker.State.HALF_OPEN);
        assertCircuitBreakerMetricsEqualTo(-1f, 3, 3, 0, 0L);

        assertThat(circuitBreaker.tryAcquirePermission()).isTrue();
        circuitBreaker.onError(0, TimeUnit.NANOSECONDS, new RuntimeException());
        assertThat(circuitBreaker.getState()).isEqualTo(CircuitBreaker.State.CLOSED);
        assertCircuitBreakerMetricsEqualTo(-1f, 0, 0, 0, 0L);
    }

    @Test
    void shouldIgnoreExceptionsAndThenTransitionToClosed() {
        circuitBreaker.transitionToOpenState();
        circuitBreaker.transitionToHalfOpenState();
        assertThat(circuitBreaker.getState()).isEqualTo(CircuitBreaker.State.HALF_OPEN);

        assertThat(circuitBreaker.tryAcquirePermission()).isTrue();
        // Should ignore NumberFormatException and release permission
        circuitBreaker.onError(0, TimeUnit.NANOSECONDS, new NumberFormatException());
        assertThat(circuitBreaker.getState()).isEqualTo(CircuitBreaker.State.HALF_OPEN);

        assertThat(circuitBreaker.tryAcquirePermission()).isTrue();
        // Should ignore NumberFormatException and release permission
        circuitBreaker.onError(0, TimeUnit.NANOSECONDS, new NumberFormatException());
        assertThat(circuitBreaker.getState()).isEqualTo(CircuitBreaker.State.HALF_OPEN);

        assertThat(circuitBreaker.tryAcquirePermission()).isTrue();
        // Should ignore NumberFormatException and release permission
        circuitBreaker.onError(0, TimeUnit.NANOSECONDS, new NumberFormatException());
        assertThat(circuitBreaker.getState()).isEqualTo(CircuitBreaker.State.HALF_OPEN);

        assertThat(circuitBreaker.tryAcquirePermission()).isTrue();
        // Should ignore NumberFormatException and release permission
        circuitBreaker.onError(0, TimeUnit.NANOSECONDS, new NumberFormatException());
        assertThat(circuitBreaker.getState()).isEqualTo(CircuitBreaker.State.HALF_OPEN);

        assertCircuitBreakerMetricsEqualTo(-1f, 0, 0, 0, 0L);

        assertThat(circuitBreaker.tryAcquirePermission()).isTrue();
        circuitBreaker.onSuccess(0, TimeUnit.NANOSECONDS); //
        assertThat(circuitBreaker.getState()).isEqualTo(CircuitBreaker.State.HALF_OPEN);

        assertThat(circuitBreaker.tryAcquirePermission()).isTrue();
        circuitBreaker.onSuccess(0, TimeUnit.NANOSECONDS); //
        assertThat(circuitBreaker.getState()).isEqualTo(CircuitBreaker.State.HALF_OPEN);

        assertThat(circuitBreaker.tryAcquirePermission()).isTrue();
        circuitBreaker.onSuccess(0, TimeUnit.NANOSECONDS); //
        assertThat(circuitBreaker.getState()).isEqualTo(CircuitBreaker.State.HALF_OPEN);

        assertCircuitBreakerMetricsEqualTo(-1f, 3, 3, 0, 0L);

        assertThat(circuitBreaker.tryAcquirePermission()).isTrue();
        circuitBreaker.onSuccess(0, TimeUnit.NANOSECONDS); //
        assertThat(circuitBreaker.getState()).isEqualTo(CircuitBreaker.State.CLOSED);

        assertCircuitBreakerMetricsEqualTo(-1f, 0, 0, 0, 0L);
    }


    @Test
    void shouldNotAllowTransitionFromClosedToHalfOpen() {
        assertThatThrownBy(() -> circuitBreaker.transitionToHalfOpenState())
            .isInstanceOf(IllegalStateTransitionException.class)
            .hasMessage(
                "CircuitBreaker 'testName' tried an illegal state transition from CLOSED to HALF_OPEN");
        assertThat(circuitBreaker.getState()).isEqualTo(CircuitBreaker.State.CLOSED);
    }

    @Test
    void shouldResetToClosedState() {
        circuitBreaker.transitionToOpenState();
        circuitBreaker.reset();
        assertThat(circuitBreaker.getState()).isEqualTo(CircuitBreaker.State.CLOSED);
    }

    @Test
    void shouldResetClosedState() {
        circuitBreaker.onSuccess(0, TimeUnit.NANOSECONDS);
        circuitBreaker.onSuccess(0, TimeUnit.NANOSECONDS);
        assertThat(circuitBreaker.getMetrics().getNumberOfSuccessfulCalls()).isEqualTo(2);

        circuitBreaker.reset();
        assertThat(circuitBreaker.getState()).isEqualTo(CircuitBreaker.State.CLOSED);
        assertThat(circuitBreaker.getMetrics().getNumberOfSuccessfulCalls()).isZero();
    }

    @Test
    void shouldResetMetricsAfterMetricsOnlyStateTransition() {
        circuitBreaker.onSuccess(0, TimeUnit.NANOSECONDS);
        circuitBreaker.onSuccess(0, TimeUnit.NANOSECONDS);
        assertThat(circuitBreaker.getMetrics().getNumberOfSuccessfulCalls()).isEqualTo(2);

        circuitBreaker.transitionToMetricsOnlyState();
        assertThat(circuitBreaker.getState()).isEqualTo(CircuitBreaker.State.METRICS_ONLY);
        assertThat(circuitBreaker.getMetrics().getNumberOfSuccessfulCalls()).isZero();
    }

    @Test
    void shouldRecordMetricsInMetricsOnlyState() {
        // A ring buffer with size 5 is used in closed state
        // Initially the CircuitBreaker is closed
        circuitBreaker.transitionToMetricsOnlyState();
        assertThat(circuitBreaker.tryAcquirePermission()).isTrue();
        assertThat(circuitBreaker.getState()).isEqualTo(CircuitBreaker.State.METRICS_ONLY);
        assertThatMetricsAreReset();
        circuitBreaker.getEventPublisher().onSuccess(mockOnSuccessEventConsumer);
        circuitBreaker.getEventPublisher().onError(mockOnErrorEventConsumer);
        circuitBreaker.getEventPublisher().onStateTransition(mockOnStateTransitionEventConsumer);
        circuitBreaker.getEventPublisher().onFailureRateExceeded(mockOnFailureRateExceededEventConsumer);

        // Call 1 is a failure
        assertThat(circuitBreaker.tryAcquirePermission()).isTrue();
        circuitBreaker.onError(0, TimeUnit.NANOSECONDS, new RuntimeException());
        verify(mockOnErrorEventConsumer).consumeEvent(any(CircuitBreakerOnErrorEvent.class));
        assertThat(circuitBreaker.getState()).isEqualTo(CircuitBreaker.State.METRICS_ONLY);
        assertCircuitBreakerMetricsEqualTo(-1f, 0, 1, 1, 0L);

        // Call 2 is a failure
        assertThat(circuitBreaker.tryAcquirePermission()).isTrue();
        circuitBreaker.onError(0, TimeUnit.NANOSECONDS, new RuntimeException());
        verify(mockOnErrorEventConsumer, times(2)).consumeEvent(any(CircuitBreakerOnErrorEvent.class));
        assertThat(circuitBreaker.getState()).isEqualTo(CircuitBreaker.State.METRICS_ONLY);
        assertCircuitBreakerMetricsEqualTo(-1f, 0, 2, 2, 0L);

        // Call 3 is a failure
        assertThat(circuitBreaker.tryAcquirePermission()).isTrue();
        circuitBreaker.onError(0, TimeUnit.NANOSECONDS, new RuntimeException());
        verify(mockOnErrorEventConsumer, times(3)).consumeEvent(any(CircuitBreakerOnErrorEvent.class));
        assertThat(circuitBreaker.getState()).isEqualTo(CircuitBreaker.State.METRICS_ONLY);
        assertCircuitBreakerMetricsEqualTo(-1f, 0, 3, 3, 0L);

        // Call 4 is a success
        assertThat(circuitBreaker.tryAcquirePermission()).isTrue();
        circuitBreaker.onSuccess(0, TimeUnit.NANOSECONDS);
        verify(mockOnSuccessEventConsumer).consumeEvent(any(CircuitBreakerOnSuccessEvent.class));
        assertThat(circuitBreaker.getState()).isEqualTo(CircuitBreaker.State.METRICS_ONLY);
        assertCircuitBreakerMetricsEqualTo(-1f, 1, 4, 3, 0L);

        // Call 5 is a success
        circuitBreaker.onSuccess(0, TimeUnit.NANOSECONDS);
        verify(mockOnSuccessEventConsumer, times(2)).consumeEvent(any(CircuitBreakerOnSuccessEvent.class));

        // The ring buffer is filled and the failure rate is above 50%
        assertThat(circuitBreaker.getState()).isEqualTo(CircuitBreaker.State.METRICS_ONLY);
        verify(mockOnStateTransitionEventConsumer, never()).consumeEvent(any(CircuitBreakerOnStateTransitionEvent.class));
        verify(mockOnFailureRateExceededEventConsumer).consumeEvent(any(CircuitBreakerOnFailureRateExceededEvent.class));
        assertThat(circuitBreaker.getMetrics().getNumberOfBufferedCalls()).isEqualTo(5);
        assertThat(circuitBreaker.getMetrics().getNumberOfFailedCalls()).isEqualTo(3);
        assertThat(circuitBreaker.getMetrics().getFailureRate()).isEqualTo(60.0f);
        assertCircuitBreakerMetricsEqualTo(60.0f, 2, 5, 3, 0L);

        circuitBreaker.onError(0, TimeUnit.NANOSECONDS, new RuntimeException());
        verify(mockOnFailureRateExceededEventConsumer).consumeEvent(any(CircuitBreakerOnFailureRateExceededEvent.class));
        verify(mockOnErrorEventConsumer, times(4)).consumeEvent(any(CircuitBreakerOnErrorEvent.class));
        assertThat(circuitBreaker.getState()).isEqualTo(CircuitBreaker.State.METRICS_ONLY);
    }

    @Test
    void shouldPublishEachEventOnceInMetricOnlyState() {
        circuitBreaker.transitionToMetricsOnlyState();
        circuitBreaker.getEventPublisher().onFailureRateExceeded(mockOnFailureRateExceededEventConsumer);
        circuitBreaker.getEventPublisher().onSlowCallRateExceeded(mockOnSlowCallRateExceededEventConsumer);

        // trigger FailureRateExceededEvent and SlowCallRateExceededEvent
        for(int times = 0; times<5; times++) {
            circuitBreaker.onError(5, TimeUnit.SECONDS, new RuntimeException());
        }

        verify(mockOnFailureRateExceededEventConsumer)
            .consumeEvent(any(CircuitBreakerOnFailureRateExceededEvent.class));
        verify(mockOnSlowCallRateExceededEventConsumer)
            .consumeEvent(any(CircuitBreakerOnSlowCallRateExceededEvent.class));
    }

    @Test
    void allCircuitBreakerStatesAllowTransitionToMetricsOnlyMode() {
        for (final CircuitBreaker.State state : CircuitBreaker.State.values()) {
            assertThatNoException().isThrownBy(() -> CircuitBreaker.StateTransition.transitionBetween(circuitBreaker.getName(), state, CircuitBreaker.State.METRICS_ONLY));
        }
    }

    @Test
    void allCircuitBreakerStatesAllowTransitionToItsOwnState() {
        for (final CircuitBreaker.State state : CircuitBreaker.State.values()) {
            assertThatNoException().isThrownBy(() -> CircuitBreaker.StateTransition.transitionBetween(circuitBreaker.getName(), state, state));
        }
    }

    @Test
    void circuitBreakerDoesNotPublishStateTransitionEventsForInternalTransitions() {
        circuitBreaker.getEventPublisher().onStateTransition(mockOnStateTransitionEventConsumer);
        int expectedNumberOfStateTransitions = 0;

        circuitBreaker.transitionToOpenState();
        expectedNumberOfStateTransitions++;
        verify(mockOnStateTransitionEventConsumer, times(expectedNumberOfStateTransitions)).consumeEvent(any(CircuitBreakerOnStateTransitionEvent.class));
        circuitBreaker.transitionToOpenState();
        verify(mockOnStateTransitionEventConsumer, times(expectedNumberOfStateTransitions)).consumeEvent(any(CircuitBreakerOnStateTransitionEvent.class));

        circuitBreaker.transitionToHalfOpenState();
        expectedNumberOfStateTransitions++;
        verify(mockOnStateTransitionEventConsumer, times(expectedNumberOfStateTransitions)).consumeEvent(any(CircuitBreakerOnStateTransitionEvent.class));
        circuitBreaker.transitionToHalfOpenState();
        verify(mockOnStateTransitionEventConsumer, times(expectedNumberOfStateTransitions)).consumeEvent(any(CircuitBreakerOnStateTransitionEvent.class));

        circuitBreaker.transitionToDisabledState();
        expectedNumberOfStateTransitions++;
        verify(mockOnStateTransitionEventConsumer, times(expectedNumberOfStateTransitions)).consumeEvent(any(CircuitBreakerOnStateTransitionEvent.class));
        circuitBreaker.transitionToDisabledState();
        verify(mockOnStateTransitionEventConsumer, times(expectedNumberOfStateTransitions)).consumeEvent(any(CircuitBreakerOnStateTransitionEvent.class));

        circuitBreaker.transitionToMetricsOnlyState();
        expectedNumberOfStateTransitions++;
        verify(mockOnStateTransitionEventConsumer, times(expectedNumberOfStateTransitions)).consumeEvent(any(CircuitBreakerOnStateTransitionEvent.class));
        circuitBreaker.transitionToMetricsOnlyState();
        verify(mockOnStateTransitionEventConsumer, times(expectedNumberOfStateTransitions)).consumeEvent(any(CircuitBreakerOnStateTransitionEvent.class));

        circuitBreaker.transitionToClosedState();
        expectedNumberOfStateTransitions++;
        verify(mockOnStateTransitionEventConsumer, times(expectedNumberOfStateTransitions)).consumeEvent(any(CircuitBreakerOnStateTransitionEvent.class));
        circuitBreaker.transitionToClosedState();
        verify(mockOnStateTransitionEventConsumer, times(expectedNumberOfStateTransitions)).consumeEvent(any(CircuitBreakerOnStateTransitionEvent.class));
    }

    @Test
    void circuitBreakerTransitionsToOpenAfterWaitDurationInHalfOpenState() throws Exception {
        circuitBreaker.transitionToOpenState();
        // Initially the CircuitBreaker is in Half Open State
        circuitBreaker.transitionToHalfOpenState();
        assertThat(circuitBreaker.getState()).isEqualTo(CircuitBreaker.State.HALF_OPEN);
        // sleeping for maxWaitDurationInHalfOpenState to expire (maxWaitDurationInHalfOpenState = 1Sec)
        Thread.sleep(2000l);
        assertThat(circuitBreaker.getState()).isEqualTo(CircuitBreaker.State.OPEN);
    }

    @Test
    void circuitBreakerTransitionsToClosedAfterWaitDurationInHalfOpenState() throws Exception {
        circuitBreaker = new CircuitBreakerStateMachine("testName", custom()
            .maxWaitDurationInHalfOpenState(Duration.ofSeconds(1))
            .transitionToStateAfterWaitDuration(CircuitBreaker.State.CLOSED)
            .build());
        circuitBreaker.transitionToOpenState();
        // Initially the CircuitBreaker is in Half Open State
        circuitBreaker.transitionToHalfOpenState();
        assertThat(circuitBreaker.getState()).isEqualTo(CircuitBreaker.State.HALF_OPEN);
        // sleeping for maxWaitDurationInHalfOpenState to expire (maxWaitDurationInHalfOpenState = 1Sec)
        Thread.sleep(2000l);
        assertThat(circuitBreaker.getState()).isEqualTo(CircuitBreaker.State.CLOSED);
    }

    @Test
    void circuitBreakerInitializeInClosedState(){
        CircuitBreaker intervalCircuitBreaker = new CircuitBreakerStateMachine("testName",
                CircuitBreakerConfig.custom()
                        .initialState(CLOSED)
                        .failureRateThreshold(50)
                        .slidingWindowSize(5)
                        .permittedNumberOfCallsInHalfOpenState(4)
                        .waitIntervalFunctionInOpenState(IntervalFunction.ofExponentialBackoff(5000L))
                        .recordException(error -> !(error instanceof NumberFormatException))
                        .clock(mockClock)
                        .build());

        assertThat(intervalCircuitBreaker.getState()).isEqualTo(CLOSED);

        intervalCircuitBreaker.transitionToOpenState();
        assertThat(intervalCircuitBreaker.getState()).isEqualTo(OPEN);
    }

    @Test
    void circuitBreakerInitializeInOpenState() throws Exception {
        CircuitBreaker intervalCircuitBreaker = new CircuitBreakerStateMachine("testName",
                CircuitBreakerConfig.custom()
                        .initialState(OPEN)
                        .failureRateThreshold(50)
                        .slidingWindowSize(1)
                        .slidingWindowType(SlidingWindowType.TIME_BASED)
                        .permittedNumberOfCallsInHalfOpenState(4)
                        .waitDurationInOpenState(Duration.ofSeconds(2))
                        .automaticTransitionFromOpenToHalfOpenEnabled(true)
                        .clock(mockClock)
                        .build());

        assertThat(intervalCircuitBreaker.getState()).isEqualTo(OPEN);
        intervalCircuitBreaker.transitionToHalfOpenState();
        assertThat(intervalCircuitBreaker.getState()).isEqualTo(HALF_OPEN);
    }

    @Test
    void circuitBreakerInitializeInMetricOnlyState(){
        CircuitBreaker intervalCircuitBreaker = new CircuitBreakerStateMachine("testName",
                CircuitBreakerConfig.custom()
                        .initialState(METRICS_ONLY)
                        .failureRateThreshold(50)
                        .slidingWindowSize(5)
                        .permittedNumberOfCallsInHalfOpenState(4)
                        .waitIntervalFunctionInOpenState(IntervalFunction.ofExponentialBackoff(5000L))
                        .recordException(error -> !(error instanceof NumberFormatException))
                        .clock(mockClock)
                        .build());

        assertThat(intervalCircuitBreaker.getState()).isEqualTo(METRICS_ONLY);
    }



    private void assertCircuitBreakerMetricsEqualTo(Float expectedFailureRate,
        Integer expectedSuccessCalls, Integer expectedBufferedCalls, Integer expectedFailedCalls,
        Long expectedNotPermittedCalls) {
        assertCircuitBreakerMetricsEqualTo(circuitBreaker, expectedFailureRate,
            expectedSuccessCalls, expectedBufferedCalls, expectedFailedCalls,
            expectedNotPermittedCalls);
    }

    private void assertCircuitBreakerMetricsEqualTo(CircuitBreaker toTest,
        Float expectedFailureRate, Integer expectedSuccessCalls, Integer expectedBufferedCalls,
        Integer expectedFailedCalls, Long expectedNotPermittedCalls) {
        final CircuitBreaker.Metrics metrics = toTest.getMetrics();
        assertThat(metrics.getFailureRate()).isEqualTo(expectedFailureRate);
        assertThat(metrics.getNumberOfSuccessfulCalls()).isEqualTo(expectedSuccessCalls);
        assertThat(metrics.getNumberOfBufferedCalls()).isEqualTo(expectedBufferedCalls);
        assertThat(metrics.getNumberOfFailedCalls()).isEqualTo(expectedFailedCalls);
        assertThat(metrics.getNumberOfNotPermittedCalls()).isEqualTo(expectedNotPermittedCalls);
    }

    private void assertThatMetricsAreReset() {
        assertCircuitBreakerMetricsEqualTo(-1f, 0, 0, 0, 0L);
    }

    /**
     * A clock set by the test, which can hold one reading: it takes the time, then waits before returning it.
     */
    private static final class SettableClock extends Clock {

        private volatile Instant instant;
        private volatile CountDownLatch read;
        private volatile CountDownLatch release;

        SettableClock(Instant instant) {
            this.instant = instant;
        }

        void set(Instant instant) {
            this.instant = instant;
        }

        void holdNextReading(CountDownLatch read, CountDownLatch release) {
            this.release = release;
            this.read = read;
        }

        @Override
        public Instant instant() {
            Instant reading = instant;
            CountDownLatch held = read;
            if (held != null) {
                read = null;
                held.countDown();
                try {
                    if (!release.await(10, TimeUnit.SECONDS)) {
                        throw new IllegalStateException("the held clock reading was never released");
                    }
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    throw new IllegalStateException(e);
                }
            }
            return reading;
        }

        @Override
        public ZoneId getZone() {
            return ZoneId.of("UTC");
        }

        @Override
        public Clock withZone(ZoneId zone) {
            throw new UnsupportedOperationException();
        }
    }

}
