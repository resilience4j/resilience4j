/*
 *
 *  Copyright 2026 Resilience4j contributors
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
import io.github.resilience4j.circuitbreaker.CircuitBreakerConfig;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static io.github.resilience4j.circuitbreaker.CircuitBreaker.State.CLOSED;
import static io.github.resilience4j.circuitbreaker.CircuitBreaker.State.FORCED_OPEN;
import static io.github.resilience4j.circuitbreaker.CircuitBreaker.State.HALF_OPEN;
import static io.github.resilience4j.circuitbreaker.CircuitBreaker.State.OPEN;
import static io.github.resilience4j.circuitbreaker.CircuitBreaker.StateTransition.CLOSED_TO_OPEN;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.mock;

/**
 * Automatic transition timers of OpenState and HalfOpenState must only start once the state is
 * installed, and must not outlive the state that started them.
 */
class CircuitBreakerAutomaticTransitionSchedulingTest {

    /**
     * A mocked scheduler that records the breaker's state whenever a timer is scheduled and,
     * optionally, runs the scheduled task inline, i.e. the earliest a real scheduler thread could
     * ever run it.
     */
    private static final class RecordingScheduler {

        final ScheduledExecutorService scheduler = mock(ScheduledExecutorService.class);
        final SchedulerFactory factory = mock(SchedulerFactory.class);
        final List<CircuitBreaker.State> statesWhenScheduled = new CopyOnWriteArrayList<>();
        final List<Runnable> tasks = new CopyOnWriteArrayList<>();
        final List<ScheduledFuture<?>> futures = new CopyOnWriteArrayList<>();
        final AtomicReference<CircuitBreaker> circuitBreaker = new AtomicReference<>();
        volatile boolean runInline;
        volatile Runnable duringSchedule;

        RecordingScheduler() {
            given(factory.getScheduler()).willReturn(scheduler);
            given(scheduler.schedule(any(Runnable.class), anyLong(), any(TimeUnit.class)))
                .willAnswer(invocation -> {
                    Runnable task = invocation.getArgument(0);
                    CircuitBreaker cb = circuitBreaker.get();
                    statesWhenScheduled.add(cb == null ? null : cb.getState());
                    tasks.add(task);
                    Runnable hook = duringSchedule;
                    // Only once: on master the timer is scheduled inside getAndUpdate(), where
                    // replacing the state makes getAndUpdate() retry and schedule again.
                    duringSchedule = null;
                    if (hook != null) {
                        hook.run();
                    }
                    if (runInline) {
                        task.run();
                    }
                    ScheduledFuture<?> future = mock(ScheduledFuture.class);
                    futures.add(future);
                    return future;
                });
        }
    }

    private static CircuitBreakerConfig.Builder autoOpenConfig() {
        return CircuitBreakerConfig.custom()
            .automaticTransitionFromOpenToHalfOpenEnabled(true)
            .waitDurationInOpenState(Duration.ofMillis(1));
    }

    @Test
    void openStateTimerIsScheduledOnlyAfterOpenStateIsInstalled() {
        RecordingScheduler s = new RecordingScheduler();
        s.runInline = true;
        CircuitBreaker cb = new CircuitBreakerStateMachine("test", autoOpenConfig().build(),
            s.factory);
        s.circuitBreaker.set(cb);

        cb.transitionToOpenState();

        assertThat(s.statesWhenScheduled).containsExactly(OPEN);
        assertThat(cb.getState()).isEqualTo(HALF_OPEN);
        assertThat(cb.tryAcquirePermission()).isTrue();
    }

    @Test
    void initialOpenStateTimerIsScheduledAfterConstruction() {
        RecordingScheduler s = new RecordingScheduler();
        s.runInline = true;
        CircuitBreaker cb = new CircuitBreakerStateMachine("test",
            autoOpenConfig().initialState(OPEN).build(), s.factory);
        s.circuitBreaker.set(cb);

        // The breaker reference does not exist yet while it is being constructed, so the state
        // cannot be observed from schedule(). Had the timer run before the initial OpenState was
        // stored, its task would have failed and the breaker would still be OPEN.
        assertThat(s.tasks).hasSize(1);
        assertThat(cb.getState()).isEqualTo(HALF_OPEN);
    }

    @Test
    void halfOpenStateTimerIsScheduledOnlyAfterHalfOpenStateIsInstalled() {
        RecordingScheduler s = new RecordingScheduler();
        CircuitBreakerConfig config = CircuitBreakerConfig.custom()
            .maxWaitDurationInHalfOpenState(Duration.ofSeconds(1))
            .transitionToStateAfterWaitDuration(CLOSED)
            .build();
        CircuitBreaker cb = new CircuitBreakerStateMachine("test", config, s.factory);
        s.circuitBreaker.set(cb);
        cb.transitionToOpenState();
        s.runInline = true;

        cb.transitionToHalfOpenState();

        assertThat(s.statesWhenScheduled).containsExactly(HALF_OPEN);
        assertThat(cb.getState()).isEqualTo(CLOSED);
    }

    @Test
    void openStateReplacedBeforeItsTimerStartsDoesNotScheduleTimer() {
        RecordingScheduler s = new RecordingScheduler();
        CircuitBreaker cb = new CircuitBreakerStateMachine("test", autoOpenConfig().build(),
            s.factory);
        s.circuitBreaker.set(cb);
        // The transition event is published after the new state is installed and before its timer
        // is started, so this replaces the OpenState in exactly that window.
        cb.getEventPublisher().onStateTransition(event -> {
            if (event.getStateTransition() == CLOSED_TO_OPEN) {
                cb.transitionToForcedOpenState();
            }
        });

        cb.transitionToOpenState();

        assertThat(cb.getState()).isEqualTo(FORCED_OPEN);
        assertThat(s.tasks).isEmpty();
    }

    @Test
    void openStateReplacedWhileItsTimerIsBeingScheduledCancelsTheTimer() {
        RecordingScheduler s = new RecordingScheduler();
        CircuitBreaker cb = new CircuitBreakerStateMachine("test", autoOpenConfig().build(),
            s.factory);
        s.circuitBreaker.set(cb);
        s.duringSchedule = cb::transitionToForcedOpenState;

        cb.transitionToOpenState();

        assertThat(cb.getState()).isEqualTo(FORCED_OPEN);
        assertThat(s.futures).hasSize(1);
        org.mockito.Mockito.verify(s.futures.get(0)).cancel(false);
    }

    @Test
    void halfOpenStateReplacedWhileItsTimerIsBeingScheduledCancelsTheTimer() {
        RecordingScheduler s = new RecordingScheduler();
        CircuitBreakerConfig config = CircuitBreakerConfig.custom()
            .maxWaitDurationInHalfOpenState(Duration.ofSeconds(1))
            .transitionToStateAfterWaitDuration(OPEN)
            .build();
        CircuitBreaker cb = new CircuitBreakerStateMachine("test", config, s.factory);
        s.circuitBreaker.set(cb);
        cb.transitionToOpenState();
        s.duringSchedule = cb::reset;

        cb.transitionToHalfOpenState();

        assertThat(cb.getState()).isEqualTo(CLOSED);
        assertThat(s.futures).hasSize(1);
        org.mockito.Mockito.verify(s.futures.get(0)).cancel(true);
    }

    @Test
    void timerOfOpenStateReplacedByResetDoesNotTransition() {
        RecordingScheduler s = new RecordingScheduler();
        CircuitBreaker cb = new CircuitBreakerStateMachine("test", autoOpenConfig().build(),
            s.factory);
        s.circuitBreaker.set(cb);
        cb.transitionToOpenState();
        assertThat(s.tasks).hasSize(1);

        cb.reset();
        // a timer task that had already started when reset() replaced the OpenState
        s.tasks.get(0).run();

        assertThat(cb.getState()).isEqualTo(CLOSED);
    }

    @Test
    void timerOfHalfOpenStateReplacedByResetDoesNotTransition() {
        RecordingScheduler s = new RecordingScheduler();
        CircuitBreakerConfig config = CircuitBreakerConfig.custom()
            .maxWaitDurationInHalfOpenState(Duration.ofSeconds(1))
            .transitionToStateAfterWaitDuration(OPEN)
            .build();
        CircuitBreaker cb = new CircuitBreakerStateMachine("test", config, s.factory);
        s.circuitBreaker.set(cb);
        cb.transitionToOpenState();
        cb.transitionToHalfOpenState();
        assertThat(s.tasks).hasSize(1);

        cb.reset();
        // a timer task that had already started when reset() replaced the HalfOpenState
        s.tasks.get(0).run();

        assertThat(cb.getState()).isEqualTo(CLOSED);
    }

    @Test
    void stressAutomaticTransitionWithMinimalWaitNeverBreaksTheBreaker() throws Exception {
        int threads = Math.max(2, Runtime.getRuntime().availableProcessors());
        ExecutorService executor = Executors.newFixedThreadPool(threads);
        AtomicInteger iterations = new AtomicInteger();
        AtomicInteger broken = new AtomicInteger();
        List<Throwable> failures = new CopyOnWriteArrayList<>();
        long deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(1500);
        CircuitBreakerConfig config = autoOpenConfig().build();
        try {
            List<Future<?>> workers = new ArrayList<>();
            for (int t = 0; t < threads; t++) {
                workers.add(executor.submit((Callable<Void>) () -> {
                    while (System.nanoTime() < deadline) {
                        CircuitBreaker cb = new CircuitBreakerStateMachine("stress", config);
                        try {
                            cb.transitionToOpenState();
                            // the automatic transition must happen; poll briefly
                            long giveUp = System.nanoTime() + TimeUnit.SECONDS.toNanos(2);
                            while (cb.getState() == OPEN && System.nanoTime() < giveUp) {
                                Thread.onSpinWait();
                            }
                            cb.tryAcquirePermission();
                            if (cb.getState() != HALF_OPEN) {
                                broken.incrementAndGet();
                            }
                        } catch (Throwable e) {
                            broken.incrementAndGet();
                            if (failures.size() < 3) {
                                failures.add(e);
                            }
                        }
                        iterations.incrementAndGet();
                    }
                    return null;
                }));
            }
            for (Future<?> worker : workers) {
                worker.get(30, TimeUnit.SECONDS);
            }
        } finally {
            executor.shutdownNow();
        }

        System.out.println("stress iterations=" + iterations.get() + " broken=" + broken.get()
            + " failures=" + failures);
        assertThat(iterations.get()).isPositive();
        assertThat(broken.get()).as("broken breakers, e.g. %s", failures).isZero();
    }
}
