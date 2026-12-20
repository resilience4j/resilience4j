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
import io.github.resilience4j.core.IntervalFunction;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.ScheduledThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static io.github.resilience4j.circuitbreaker.CircuitBreaker.State.FORCED_OPEN;
import static io.github.resilience4j.circuitbreaker.CircuitBreaker.State.HALF_OPEN;
import static io.github.resilience4j.circuitbreaker.CircuitBreaker.State.OPEN;
import static io.github.resilience4j.circuitbreaker.CircuitBreaker.StateTransition.CLOSED_TO_OPEN;
import static io.github.resilience4j.circuitbreaker.CircuitBreaker.StateTransition.HALF_OPEN_TO_OPEN;
import static io.github.resilience4j.circuitbreaker.CircuitBreaker.StateTransition.OPEN_TO_HALF_OPEN;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.BDDMockito.given;
import static org.mockito.BDDMockito.then;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;

/**
 * The automatic transitions of OPEN and HALF_OPEN: a timer never runs before its state is
 * installed, and a state that has been replaced (or its timer) never moves the CircuitBreaker.
 */
class CircuitBreakerTimerStateTest {

    private static final int WAIT_SECONDS = 10;

    private MockClock mockClock;
    private ScheduledExecutorService scheduler;
    private SchedulerFactory schedulerFactory;
    private final List<Runnable> scheduled = new CopyOnWriteArrayList<>();
    private final List<ScheduledFuture<?>> futures = new CopyOnWriteArrayList<>();

    @BeforeEach
    void setUp() {
        mockClock = MockClock.at(2019, 1, 1, 12, 0, 0, ZoneId.of("UTC"));
        scheduler = mock(ScheduledExecutorService.class);
        schedulerFactory = mock(SchedulerFactory.class);
        given(schedulerFactory.getScheduler()).willReturn(scheduler);
        given(scheduler.schedule(any(Runnable.class), anyLong(), any(TimeUnit.class)))
            .willAnswer(invocation -> {
                scheduled.add(invocation.getArgument(0));
                ScheduledFuture<?> future = mock(ScheduledFuture.class);
                futures.add(future);
                return future;
            });
    }

    /**
     * With automatic transition on, the timer can fire before the new OPEN state is installed
     * (a wait of zero, an instant already past, a busy machine). This scheduler runs the task
     * before schedule() returns, the earliest a real one could. On master the task failed and the
     * transition to HALF_OPEN was lost; the CircuitBreaker stayed OPEN.
     */
    @Test
    void timerThatFiresAtOnceRunsAfterItsStateIsInstalled() {
        ScheduledExecutorService immediate = mock(ScheduledExecutorService.class);
        given(immediate.schedule(any(Runnable.class), anyLong(), any(TimeUnit.class)))
            .willAnswer(invocation -> {
                ScheduledFuture<?> future = mock(ScheduledFuture.class);
                given(future.isDone()).willReturn(true);
                try {
                    ((Runnable) invocation.getArgument(0)).run();
                } catch (RuntimeException e) {
                    // a scheduled task's exception is kept in its future, never thrown here
                }
                return future;
            });
        given(schedulerFactory.getScheduler()).willReturn(immediate);
        CircuitBreaker circuitBreaker = new CircuitBreakerStateMachine("testName",
            CircuitBreakerConfig.custom()
                .automaticTransitionFromOpenToHalfOpenEnabled(true)
                .clock(mockClock)
                .build(),
            schedulerFactory);
        List<CircuitBreaker.StateTransition> transitions = new CopyOnWriteArrayList<>();
        circuitBreaker.getEventPublisher()
            .onStateTransition(event -> transitions.add(event.getStateTransition()));

        circuitBreaker.transitionToOpenStateFor(Duration.ZERO);

        assertThat(circuitBreaker.getState()).isEqualTo(HALF_OPEN);
        // the OPEN transition is published before its timer can publish the next one
        assertThat(transitions).containsExactly(CLOSED_TO_OPEN, OPEN_TO_HALF_OPEN);
        assertThat(circuitBreaker.tryAcquirePermission()).isTrue();
    }

    @Test
    void openStateThatFailuresInstallArmsItsTimer() {
        CircuitBreaker circuitBreaker = new CircuitBreakerStateMachine("testName",
            CircuitBreakerConfig.custom()
                .slidingWindowSize(1)
                .minimumNumberOfCalls(1)
                .automaticTransitionFromOpenToHalfOpenEnabled(true)
                .clock(mockClock)
                .build(),
            schedulerFactory);

        circuitBreaker.onError(0, TimeUnit.MILLISECONDS, new RuntimeException());

        assertThat(circuitBreaker.getState()).isEqualTo(OPEN);
        assertThat(scheduled).hasSize(1);
        scheduled.get(0).run();
        assertThat(circuitBreaker.getState()).isEqualTo(HALF_OPEN);
    }

    @Test
    void initialOpenStateArmsItsTimer() {
        CircuitBreaker circuitBreaker = new CircuitBreakerStateMachine("testName",
            CircuitBreakerConfig.custom()
                .initialState(OPEN)
                .automaticTransitionFromOpenToHalfOpenEnabled(true)
                .clock(mockClock)
                .build(),
            schedulerFactory);

        assertThat(scheduled).hasSize(1);
        scheduled.get(0).run();
        assertThat(circuitBreaker.getState()).isEqualTo(HALF_OPEN);
    }

    /**
     * An OPEN state replaced while its timer was being scheduled: the competing transition
     * happens inside schedule(), where the state is installed but its future is not stored yet,
     * so the replacing transition cannot cancel it and only the state's own check after storing
     * can. Even uncanceled, the timer must not move the newer state.
     */
    @Test
    void timerOfAStateReplacedWhileItWasBeingScheduledIsCanceled() {
        AtomicReference<CircuitBreaker> breaker = new AtomicReference<>();
        AtomicBoolean replaced = new AtomicBoolean();
        ScheduledFuture<?> future = mock(ScheduledFuture.class);
        given(scheduler.schedule(any(Runnable.class), anyLong(), any(TimeUnit.class)))
            .willAnswer(invocation -> {
                scheduled.add(invocation.getArgument(0));
                if (replaced.compareAndSet(false, true)) {
                    breaker.get().transitionToForcedOpenState();
                }
                return future;
            });
        CircuitBreaker circuitBreaker = new CircuitBreakerStateMachine("testName",
            CircuitBreakerConfig.custom()
                .automaticTransitionFromOpenToHalfOpenEnabled(true)
                .clock(mockClock)
                .build(),
            schedulerFactory);
        breaker.set(circuitBreaker);

        circuitBreaker.transitionToOpenState();

        then(future).should().cancel(false);
        scheduled.get(0).run();
        assertThat(circuitBreaker.getState()).isEqualTo(FORCED_OPEN);
    }

    @Test
    void halfOpenTimerOfAStateReplacedWhileItWasBeingScheduledIsCanceled() {
        AtomicReference<CircuitBreaker> breaker = new AtomicReference<>();
        AtomicBoolean replaced = new AtomicBoolean();
        ScheduledFuture<?> future = mock(ScheduledFuture.class);
        given(scheduler.schedule(any(Runnable.class), anyLong(), any(TimeUnit.class)))
            .willAnswer(invocation -> {
                scheduled.add(invocation.getArgument(0));
                if (replaced.compareAndSet(false, true)) {
                    breaker.get().transitionToForcedOpenState();
                }
                return future;
            });
        CircuitBreaker circuitBreaker = new CircuitBreakerStateMachine("testName",
            CircuitBreakerConfig.custom()
                .maxWaitDurationInHalfOpenState(Duration.ofSeconds(WAIT_SECONDS))
                .transitionToStateAfterWaitDuration(OPEN)
                .clock(mockClock)
                .build(),
            schedulerFactory);
        breaker.set(circuitBreaker);
        circuitBreaker.transitionToOpenState();

        circuitBreaker.transitionToHalfOpenState();

        then(future).should().cancel(false);
        scheduled.get(0).run();
        assertThat(circuitBreaker.getState()).isEqualTo(FORCED_OPEN);
    }

    @Test
    void resetCancelsTheOpenTimer() {
        CircuitBreaker circuitBreaker = new CircuitBreakerStateMachine("testName",
            CircuitBreakerConfig.custom()
                .automaticTransitionFromOpenToHalfOpenEnabled(true)
                .clock(mockClock)
                .build(),
            schedulerFactory);
        circuitBreaker.transitionToOpenState();

        circuitBreaker.reset();

        then(futures.get(0)).should().cancel(false);
        scheduled.get(0).run();
        assertThat(circuitBreaker.getState()).isEqualTo(CircuitBreaker.State.CLOSED);
    }

    @Test
    void resetCancelsTheHalfOpenTimer() {
        CircuitBreaker circuitBreaker = new CircuitBreakerStateMachine("testName",
            CircuitBreakerConfig.custom()
                .maxWaitDurationInHalfOpenState(Duration.ofSeconds(WAIT_SECONDS))
                .clock(mockClock)
                .build(),
            schedulerFactory);
        circuitBreaker.transitionToOpenState();
        circuitBreaker.transitionToHalfOpenState();

        circuitBreaker.reset();

        then(futures.get(0)).should().cancel(false);
        then(futures.get(0)).should(never()).cancel(true);
        scheduled.get(0).run();
        assertThat(circuitBreaker.getState()).isEqualTo(CircuitBreaker.State.CLOSED);
    }

    /**
     * When the max wait timer of HALF_OPEN ends that state, it is the thread making the
     * transition, and it must not interrupt itself: on master its event consumers ran with the
     * thread's interrupt flag set.
     */
    @Test
    void halfOpenTimerDoesNotInterruptItself() throws Exception {
        ScheduledThreadPoolExecutor realScheduler = new ScheduledThreadPoolExecutor(1);
        try {
            given(schedulerFactory.getScheduler()).willReturn(realScheduler);
            CircuitBreaker circuitBreaker = new CircuitBreakerStateMachine("testName",
                CircuitBreakerConfig.custom()
                    .maxWaitDurationInHalfOpenState(Duration.ofMillis(20))
                    .transitionToStateAfterWaitDuration(OPEN)
                    .build(),
                schedulerFactory);
            CountDownLatch transitioned = new CountDownLatch(1);
            AtomicReference<Boolean> interrupted = new AtomicReference<>();
            circuitBreaker.getEventPublisher().onStateTransition(event -> {
                if (event.getStateTransition() == HALF_OPEN_TO_OPEN) {
                    interrupted.set(Thread.currentThread().isInterrupted());
                    transitioned.countDown();
                }
            });

            circuitBreaker.transitionToOpenState();
        circuitBreaker.transitionToHalfOpenState();

            assertThat(transitioned.await(5, TimeUnit.SECONDS)).as("max wait timer ran").isTrue();
            assertThat(interrupted.get()).as("timer thread interrupted in its event consumer").isFalse();
        } finally {
            realScheduler.shutdownNow();
        }
    }

    @Test
    void replacedOpenStateDoesNotMoveForcedOpenToHalfOpen() throws Exception {
        HoldingClock clock = new HoldingClock(mockClock);
        CircuitBreaker circuitBreaker = new CircuitBreakerStateMachine("testName",
            CircuitBreakerConfig.custom()
                .waitDurationInOpenState(Duration.ofSeconds(WAIT_SECONDS))
                .clock(clock)
                .build(),
            schedulerFactory);
        circuitBreaker.transitionToOpenState();
        mockClock.advanceBySeconds(WAIT_SECONDS + 1);

        boolean permitted = callWhileStateIsReplaced(circuitBreaker, clock,
            circuitBreaker::transitionToForcedOpenState);

        assertThat(permitted).isFalse();
        assertThat(circuitBreaker.getState()).isEqualTo(FORCED_OPEN);
        // one refused call, counted once (FORCED_OPEN publishes no events)
        assertThat(circuitBreaker.getMetrics().getNumberOfNotPermittedCalls()).isOne();
    }

    /**
     * The older OPEN state's wait is over, the newer one's is not. The two share their metrics, so
     * a refusal counted by both would show twice.
     */
    @Test
    void replacedOpenStateDoesNotEndANewerOpenStateEarly() throws Exception {
        HoldingClock clock = new HoldingClock(mockClock);
        CircuitBreaker circuitBreaker = new CircuitBreakerStateMachine("testName",
            CircuitBreakerConfig.custom()
                .waitDurationInOpenState(Duration.ofSeconds(WAIT_SECONDS))
                .clock(clock)
                .build(),
            schedulerFactory);
        AtomicInteger notPermittedEvents = new AtomicInteger();
        circuitBreaker.getEventPublisher().onCallNotPermitted(event -> notPermittedEvents.incrementAndGet());
        circuitBreaker.transitionToOpenState();
        mockClock.advanceBySeconds(WAIT_SECONDS + 1);
        Instant twoHoursLater = mockClock.instant().plus(Duration.ofHours(2));

        boolean permitted = callWhileStateIsReplaced(circuitBreaker, clock,
            () -> circuitBreaker.transitionToOpenStateUntil(twoHoursLater));

        assertThat(permitted).isFalse();
        assertThat(circuitBreaker.getState()).isEqualTo(OPEN);
        assertThat(circuitBreaker.getMetrics().getNumberOfNotPermittedCalls()).isOne();
        assertThat(notPermittedEvents).hasValue(1);
        assertThat(circuitBreaker.tryAcquirePermission()).isFalse();
    }

    /**
     * The failing trial call has decided to reopen and is building the OPEN state (inside the
     * configured wait function) when the state is forced open. The forced state must stay. This
     * places the replacement between the transition's check of the current state and its
     * compareAndSet, which no other test does.
     */
    @Test
    void halfOpenDecisionDoesNotReplaceAStateForcedWhileItWasBeingBuilt() throws Exception {
        HoldingWaitFunction wait = new HoldingWaitFunction();
        CircuitBreaker circuitBreaker = new CircuitBreakerStateMachine("testName",
            CircuitBreakerConfig.custom()
                .permittedNumberOfCallsInHalfOpenState(1)
                .waitIntervalFunctionInOpenState(wait)
                .clock(mockClock)
                .build(),
            schedulerFactory);
        circuitBreaker.transitionToOpenState();
        circuitBreaker.transitionToHalfOpenState();
        assertThat(circuitBreaker.tryAcquirePermission()).isTrue();

        runWhileStateIsReplaced(wait,
            () -> circuitBreaker.onError(0, TimeUnit.MILLISECONDS, new RuntimeException()),
            circuitBreaker::transitionToForcedOpenState);

        assertThat(circuitBreaker.getState()).isEqualTo(FORCED_OPEN);
    }

    @Test
    void halfOpenTimerDoesNotReplaceAStateForcedWhileItWasBeingBuilt() throws Exception {
        HoldingWaitFunction wait = new HoldingWaitFunction();
        CircuitBreaker circuitBreaker = new CircuitBreakerStateMachine("testName",
            CircuitBreakerConfig.custom()
                .maxWaitDurationInHalfOpenState(Duration.ofSeconds(WAIT_SECONDS))
                .transitionToStateAfterWaitDuration(OPEN)
                .waitIntervalFunctionInOpenState(wait)
                .clock(mockClock)
                .build(),
            schedulerFactory);
        circuitBreaker.transitionToOpenState();
        circuitBreaker.transitionToHalfOpenState();
        ArgumentCaptor<Runnable> timer = ArgumentCaptor.forClass(Runnable.class);
        then(scheduler).should(times(1)).schedule(timer.capture(), anyLong(), any(TimeUnit.class));

        runWhileStateIsReplaced(wait, timer.getValue(), circuitBreaker::transitionToForcedOpenState);

        assertThat(circuitBreaker.getState()).isEqualTo(FORCED_OPEN);
    }

    /**
     * A clock that holds one chosen thread inside its next reading until the test releases it, so
     * the test can replace the state while that thread is between reading the state and acting on
     * it.
     */
    private static final class HoldingClock extends Clock {

        private final MockClock delegate;
        private volatile Thread heldThread;
        private final CountDownLatch reached = new CountDownLatch(1);
        private final CountDownLatch release = new CountDownLatch(1);
        private volatile boolean releasedByTest;

        HoldingClock(MockClock delegate) {
            this.delegate = delegate;
        }

        @Override
        public Instant instant() {
            if (Thread.currentThread() == heldThread) {
                heldThread = null;
                reached.countDown();
                releasedByTest = awaitQuietly(release);
            }
            return delegate.instant();
        }

        @Override
        public ZoneId getZone() {
            return delegate.getZone();
        }

        @Override
        public Clock withZone(ZoneId zone) {
            throw new UnsupportedOperationException();
        }
    }

    /**
     * A wait interval function that holds one chosen thread until the test releases it.
     */
    private static final class HoldingWaitFunction implements IntervalFunction {

        private volatile Thread heldThread;
        private final CountDownLatch reached = new CountDownLatch(1);
        private final CountDownLatch release = new CountDownLatch(1);
        private volatile boolean releasedByTest;

        @Override
        public Long apply(Integer attempt) {
            if (Thread.currentThread() == heldThread) {
                heldThread = null;
                reached.countDown();
                releasedByTest = awaitQuietly(release);
            }
            return TimeUnit.SECONDS.toMillis(WAIT_SECONDS);
        }
    }

    private static boolean callWhileStateIsReplaced(CircuitBreaker circuitBreaker,
                                                    HoldingClock clock,
                                                    Runnable replaceState) throws Exception {
        CompletableFuture<Boolean> call = new CompletableFuture<>();
        Thread caller = new Thread(() -> {
            try {
                call.complete(circuitBreaker.tryAcquirePermission());
            } catch (Throwable t) {
                call.completeExceptionally(t);
            }
        });
        clock.heldThread = caller;
        caller.start();
        try {
            assertThat(clock.reached.await(5, TimeUnit.SECONDS)).as("caller reached the clock").isTrue();
            replaceState.run();
        } finally {
            clock.release.countDown();
        }
        boolean permitted = call.get(5, TimeUnit.SECONDS);
        assertThat(clock.releasedByTest).as("caller released by the test, not by a timeout").isTrue();
        return permitted;
    }

    private static void runWhileStateIsReplaced(HoldingWaitFunction wait, Runnable decision,
                                                Runnable replaceState) throws Exception {
        CompletableFuture<Void> worker = new CompletableFuture<>();
        Thread thread = new Thread(() -> {
            try {
                decision.run();
                worker.complete(null);
            } catch (Throwable t) {
                worker.completeExceptionally(t);
            }
        });
        wait.heldThread = thread;
        thread.start();
        try {
            assertThat(wait.reached.await(5, TimeUnit.SECONDS)).as("decision reached the wait function").isTrue();
            replaceState.run();
        } finally {
            wait.release.countDown();
        }
        worker.get(5, TimeUnit.SECONDS);
        assertThat(wait.releasedByTest).as("decision released by the test, not by a timeout").isTrue();
    }

    private static boolean awaitQuietly(CountDownLatch latch) {
        try {
            return latch.await(5, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return false;
        }
    }
}
