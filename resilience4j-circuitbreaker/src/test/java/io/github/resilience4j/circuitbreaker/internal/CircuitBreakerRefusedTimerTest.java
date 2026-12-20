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

import com.statemachinesystems.mockclock.MockClock;
import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import io.github.resilience4j.circuitbreaker.CircuitBreakerConfig;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.time.ZoneId;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static io.github.resilience4j.circuitbreaker.CircuitBreaker.State.CLOSED;
import static io.github.resilience4j.circuitbreaker.CircuitBreaker.State.HALF_OPEN;
import static io.github.resilience4j.circuitbreaker.CircuitBreaker.State.OPEN;
import static io.github.resilience4j.circuitbreaker.CircuitBreaker.StateTransition.CLOSED_TO_OPEN;
import static io.github.resilience4j.circuitbreaker.CircuitBreaker.StateTransition.HALF_OPEN_TO_CLOSED;
import static io.github.resilience4j.circuitbreaker.CircuitBreaker.StateTransition.HALF_OPEN_TO_OPEN;
import static io.github.resilience4j.circuitbreaker.CircuitBreaker.StateTransition.OPEN_TO_HALF_OPEN;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.BDDMockito.given;
import static org.mockito.BDDMockito.then;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;

/**
 * What the CircuitBreaker does when the scheduler refuses an automatic transition's timer (a
 * scheduler that has been shut down, one of the routes in #2038). The refusal is logged and never
 * reaches the caller. A refused HALF_OPEN max wait is enforced by the first permission request
 * after it. A refused OPEN timer is not retried: the first call after the wait duration moves the
 * CircuitBreaker to HALF_OPEN, as it does without automatic transition.
 */
class CircuitBreakerRefusedTimerTest {

    private MockClock clock;
    private ScheduledExecutorService scheduler;
    private SchedulerFactory schedulerFactory;
    /** Tasks the scheduler accepted (after it stopped refusing). */
    private final List<Runnable> accepted = new CopyOnWriteArrayList<>();
    /** How many schedule() calls are still refused; -1 refuses forever. */
    private final AtomicInteger refusalsLeft = new AtomicInteger(-1);
    private final List<CircuitBreaker.StateTransition> transitions = new CopyOnWriteArrayList<>();

    @BeforeEach
    void setUp() {
        clock = MockClock.at(2026, 1, 1, 12, 0, 0, ZoneId.of("UTC"));
        scheduler = mock(ScheduledExecutorService.class);
        schedulerFactory = mock(SchedulerFactory.class);
        given(schedulerFactory.getScheduler()).willReturn(scheduler);
        given(scheduler.schedule(any(Runnable.class), anyLong(), any(TimeUnit.class)))
            .willAnswer(invocation -> {
                int left = refusalsLeft.get();
                if (left != 0) {
                    if (left > 0) {
                        refusalsLeft.decrementAndGet();
                    }
                    throw new RejectedExecutionException("scheduler is shut down");
                }
                accepted.add(invocation.getArgument(0));
                return mock(ScheduledFuture.class);
            });
    }

    private CircuitBreaker circuitBreaker(CircuitBreakerConfig.Builder config) {
        CircuitBreaker circuitBreaker = new CircuitBreakerStateMachine("testName",
            config.clock(clock).build(), schedulerFactory);
        circuitBreaker.getEventPublisher()
            .onStateTransition(event -> transitions.add(event.getStateTransition()));
        return circuitBreaker;
    }

    private void runAcceptedTimers() {
        for (Runnable task : List.copyOf(accepted)) {
            task.run();
        }
    }

    /**
     * HALF_OPEN with a max wait is installed, its timer is refused, and the trial calls never
     * finish. The CircuitBreaker must still leave HALF_OPEN once the max wait has passed. On
     * master the call that moves OPEN to HALF_OPEN fails and every later call overflows the stack.
     */
    @Test
    void halfOpenMaxWaitIsEnforcedAfterTheTimerWasRefused() {
        CircuitBreaker circuitBreaker = circuitBreaker(CircuitBreakerConfig.custom()
            .waitDurationInOpenState(Duration.ofSeconds(10))
            .permittedNumberOfCallsInHalfOpenState(2)
            .maxWaitDurationInHalfOpenState(Duration.ofSeconds(30))
            .transitionToStateAfterWaitDuration(OPEN));
        circuitBreaker.transitionToOpenState();
        clock.advanceBy(Duration.ofSeconds(11));

        // both trial calls are permitted, and the caller never sees the refusal
        assertThat(circuitBreaker.tryAcquirePermission()).isTrue();
        assertThat(circuitBreaker.getState()).isEqualTo(HALF_OPEN);
        assertThat(circuitBreaker.tryAcquirePermission()).isTrue();

        clock.advanceBy(Duration.ofSeconds(31));
        runAcceptedTimers();
        boolean permittedAfterMaxWait = circuitBreaker.tryAcquirePermission();

        assertThat(circuitBreaker.getState())
            .as("state 31 s after the 30 s max wait in HALF_OPEN")
            .isEqualTo(OPEN);
        assertThat(permittedAfterMaxWait).isFalse();
        assertThat(transitions).containsExactly(CLOSED_TO_OPEN, OPEN_TO_HALF_OPEN, HALF_OPEN_TO_OPEN);
        // the refused timer is not retried
        then(scheduler).should(times(1)).schedule(any(Runnable.class), anyLong(), any(TimeUnit.class));
    }

    @Test
    void halfOpenMaxWaitToClosedIsEnforcedAfterTheTimerWasRefused() {
        CircuitBreaker circuitBreaker = circuitBreaker(CircuitBreakerConfig.custom()
            .waitDurationInOpenState(Duration.ofSeconds(10))
            .permittedNumberOfCallsInHalfOpenState(1)
            .maxWaitDurationInHalfOpenState(Duration.ofSeconds(30))
            .transitionToStateAfterWaitDuration(CLOSED));
        circuitBreaker.transitionToOpenState();
        clock.advanceBy(Duration.ofSeconds(11));
        assertThat(circuitBreaker.tryAcquirePermission()).isTrue();

        clock.advanceBy(Duration.ofSeconds(31));

        assertThat(circuitBreaker.tryAcquirePermission()).isTrue();
        assertThat(circuitBreaker.getState()).isEqualTo(CLOSED);
        assertThat(transitions).containsExactly(CLOSED_TO_OPEN, OPEN_TO_HALF_OPEN, HALF_OPEN_TO_CLOSED);
    }

    @Test
    void halfOpenWithARefusedTimerStaysHalfOpenUntilTheMaxWaitHasPassed() {
        CircuitBreaker circuitBreaker = circuitBreaker(CircuitBreakerConfig.custom()
            .waitDurationInOpenState(Duration.ofSeconds(10))
            .permittedNumberOfCallsInHalfOpenState(1)
            .maxWaitDurationInHalfOpenState(Duration.ofSeconds(30))
            .transitionToStateAfterWaitDuration(OPEN));
        circuitBreaker.transitionToOpenState();
        clock.advanceBy(Duration.ofSeconds(11));
        assertThat(circuitBreaker.tryAcquirePermission()).isTrue();

        clock.advanceBy(Duration.ofSeconds(29));

        assertThat(circuitBreaker.tryAcquirePermission()).isFalse();
        assertThat(circuitBreaker.getState()).isEqualTo(HALF_OPEN);
        assertThat(circuitBreaker.getMetrics().getNumberOfNotPermittedCalls()).isOne();
    }

    /**
     * The max wait has passed while a failing trial call is still deciding to reopen (it is inside
     * the configured wait function). A permission request then answers as HALF_OPEN, without
     * recursing, and the failing call's decision stands.
     */
    @Test
    void permissionRequestAfterTheMaxWaitDefersToADecisionUnderWay() throws Exception {
        Thread[] held = new Thread[1];
        CountDownLatch reached = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        CircuitBreaker circuitBreaker = circuitBreaker(CircuitBreakerConfig.custom()
            .permittedNumberOfCallsInHalfOpenState(1)
            .maxWaitDurationInHalfOpenState(Duration.ofSeconds(30))
            .transitionToStateAfterWaitDuration(CLOSED)
            .waitIntervalFunctionInOpenState(attempt -> {
                if (Thread.currentThread() == held[0]) {
                    reached.countDown();
                    try {
                        release.await(5, TimeUnit.SECONDS);
                    } catch (InterruptedException e) {
                        Thread.currentThread().interrupt();
                    }
                }
                return 10_000L;
            }));
        circuitBreaker.transitionToOpenState();
        circuitBreaker.transitionToHalfOpenState();
        assertThat(circuitBreaker.tryAcquirePermission()).isTrue();
        CompletableFuture<Void> failingCall = new CompletableFuture<>();
        Thread thread = new Thread(() -> {
            try {
                circuitBreaker.onError(0, TimeUnit.MILLISECONDS, new IllegalStateException());
                failingCall.complete(null);
            } catch (Throwable t) {
                failingCall.completeExceptionally(t);
            }
        });
        held[0] = thread;
        thread.start();
        boolean permitted;
        try {
            assertThat(reached.await(5, TimeUnit.SECONDS)).as("failing call is deciding").isTrue();
            clock.advanceBy(Duration.ofSeconds(31));
            permitted = circuitBreaker.tryAcquirePermission();
            assertThat(circuitBreaker.getState()).isEqualTo(HALF_OPEN);
        } finally {
            release.countDown();
        }
        failingCall.get(5, TimeUnit.SECONDS);

        assertThat(permitted).as("the one trial permit is taken").isFalse();
        assertThat(circuitBreaker.getState()).isEqualTo(OPEN);
        assertThat(transitions).containsExactly(CLOSED_TO_OPEN, OPEN_TO_HALF_OPEN, HALF_OPEN_TO_OPEN);
    }

    /**
     * OPEN with automatic transition is installed and its timer is refused once. The timer is not
     * retried, so with no calls the CircuitBreaker stays OPEN after the wait; the first call after
     * the wait moves it to HALF_OPEN and is permitted.
     */
    @Test
    void openStateWhoseTimerWasRefusedMovesToHalfOpenOnTheFirstCallAfterTheWait() {
        refusalsLeft.set(1);
        CircuitBreaker circuitBreaker = circuitBreaker(CircuitBreakerConfig.custom()
            .waitDurationInOpenState(Duration.ofSeconds(10))
            .automaticTransitionFromOpenToHalfOpenEnabled(true));

        Throwable thrown = catchThrowable(circuitBreaker::transitionToOpenState);
        clock.advanceBy(Duration.ofSeconds(11));
        runAcceptedTimers();

        assertThat(thrown).isNull();
        assertThat(circuitBreaker.getState())
            .as("no automatic move after a refused timer; the next call makes it")
            .isEqualTo(OPEN);
        assertThat(circuitBreaker.tryAcquirePermission()).isTrue();
        assertThat(circuitBreaker.getState()).isEqualTo(HALF_OPEN);
        assertThat(transitions).containsExactly(CLOSED_TO_OPEN, OPEN_TO_HALF_OPEN);
    }

    /**
     * The caller whose failing call trips the CircuitBreaker gets its own exception back, not the
     * scheduler's refusal.
     */
    @Test
    void callerGetsItsOwnExceptionWhenItsFailureOpensTheBreaker() {
        CircuitBreaker circuitBreaker = circuitBreaker(CircuitBreakerConfig.custom()
            .slidingWindowSize(1)
            .minimumNumberOfCalls(1)
            .failureRateThreshold(50)
            .automaticTransitionFromOpenToHalfOpenEnabled(true));
        IllegalStateException boom = new IllegalStateException("boom");

        Throwable thrown = catchThrowable(() -> circuitBreaker.executeSupplier(() -> {
            throw boom;
        }));

        assertThat(thrown).as("exception the caller received").isSameAs(boom);
        assertThat(circuitBreaker.getState()).isEqualTo(OPEN);
        assertThat(transitions).containsExactly(CLOSED_TO_OPEN);
    }

    @Test
    void breakerStillOpensAfterARefusedOpenTimer() {
        refusalsLeft.set(1);
        CircuitBreaker circuitBreaker = circuitBreaker(CircuitBreakerConfig.custom()
            .slidingWindowSize(1)
            .minimumNumberOfCalls(1)
            .failureRateThreshold(50)
            .automaticTransitionFromOpenToHalfOpenEnabled(true));

        catchThrowable(() -> circuitBreaker.onError(0, TimeUnit.MILLISECONDS, new IllegalStateException("1")));
        catchThrowable(() -> circuitBreaker.onError(0, TimeUnit.MILLISECONDS, new IllegalStateException("2")));

        assertThat(circuitBreaker.getState()).as("state after two failures, window of 1").isEqualTo(OPEN);
    }
}
