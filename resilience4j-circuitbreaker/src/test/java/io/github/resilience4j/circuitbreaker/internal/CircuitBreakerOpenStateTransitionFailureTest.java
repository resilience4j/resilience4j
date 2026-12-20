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

import com.statemachinesystems.mockclock.MockClock;
import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import io.github.resilience4j.circuitbreaker.CircuitBreakerConfig;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.time.ZoneId;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;

import static io.github.resilience4j.circuitbreaker.CircuitBreaker.State.HALF_OPEN;
import static io.github.resilience4j.circuitbreaker.CircuitBreaker.State.OPEN;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.BDDMockito.given;
import static org.mockito.BDDMockito.willThrow;
import static org.mockito.Mockito.mock;

/**
 * A failed OPEN to HALF_OPEN transition must not leave the OpenState unusable.
 */
class CircuitBreakerOpenStateTransitionFailureTest {

    private MockClock clock;
    private ScheduledExecutorService scheduler;
    private CircuitBreaker circuitBreaker;

    @BeforeEach
    void setUp() {
        clock = MockClock.at(2026, 1, 1, 12, 0, 0, ZoneId.of("UTC"));
        scheduler = mock(ScheduledExecutorService.class);
        SchedulerFactory schedulerFactory = mock(SchedulerFactory.class);
        given(schedulerFactory.getScheduler()).willReturn(scheduler);

        CircuitBreakerConfig config = CircuitBreakerConfig.custom()
            .clock(clock)
            .waitDurationInOpenState(Duration.ofSeconds(10))
            // the HalfOpenState constructor schedules its timeout task on the scheduler
            .maxWaitDurationInHalfOpenState(Duration.ofSeconds(30))
            .transitionToStateAfterWaitDuration(OPEN)
            .automaticTransitionFromOpenToHalfOpenEnabled(false)
            .build();
        circuitBreaker = new CircuitBreakerStateMachine("testName", config, schedulerFactory);
    }

    @Test
    void shouldNotRecurseAfterTransitionToHalfOpenFailed() {
        circuitBreaker.transitionToOpenState();
        clock.advanceBy(Duration.ofSeconds(11));
        willThrow(new RejectedExecutionException("scheduler is shut down"))
            .given(scheduler).schedule(any(Runnable.class), anyLong(), any(TimeUnit.class));

        // The HalfOpenState is installed before its timeout task is scheduled, so the scheduler
        // failure is reported after the transition and the breaker is left in HALF_OPEN.
        assertThatThrownBy(() -> circuitBreaker.tryAcquirePermission())
            .isInstanceOf(RejectedExecutionException.class);
        assertThat(circuitBreaker.getState()).isEqualTo(HALF_OPEN);
        // later calls are handled by the HalfOpenState, none of them overflows the stack
        assertThat(circuitBreaker.tryAcquirePermission()).isTrue();
    }

    @Test
    void shouldTransitionToHalfOpenOnceTheSchedulerRecovers() {
        circuitBreaker.transitionToOpenState();
        clock.advanceBy(Duration.ofSeconds(11));
        ScheduledFuture<?> future = mock(ScheduledFuture.class);
        willThrow(new RejectedExecutionException("scheduler is shut down"))
            .willReturn(future)
            .given(scheduler).schedule(any(Runnable.class), anyLong(), any(TimeUnit.class));

        assertThatThrownBy(() -> circuitBreaker.tryAcquirePermission())
            .isInstanceOf(RejectedExecutionException.class);

        assertThat(circuitBreaker.tryAcquirePermission()).isTrue();
        assertThat(circuitBreaker.getState()).isEqualTo(HALF_OPEN);
    }
}
