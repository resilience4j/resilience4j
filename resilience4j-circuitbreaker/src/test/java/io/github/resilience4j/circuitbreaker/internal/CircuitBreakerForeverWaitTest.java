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
import io.github.resilience4j.circuitbreaker.CircuitBreakerConfig;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

import static io.github.resilience4j.circuitbreaker.CircuitBreaker.State.OPEN;
import static io.github.resilience4j.circuitbreaker.utils.CircuitBreakerResultUtils.ifFailedWith;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.BDDMockito.given;
import static org.mockito.BDDMockito.then;
import static org.mockito.Mockito.mock;

/**
 * A wait of "forever" opens the circuit breaker and keeps it open.
 */
class CircuitBreakerForeverWaitTest {

    private static class BannedException extends RuntimeException {
    }

    @Test
    void shouldOpenWhenTheResultAsksToWaitUntilInstantMax() {
        CircuitBreaker circuitBreaker = CircuitBreaker.of("testName", CircuitBreakerConfig.custom()
            .transitionOnResult(ifFailedWith(BannedException.class).thenOpenUntil(e -> Instant.MAX))
            .build());

        circuitBreaker.onError(0, TimeUnit.NANOSECONDS, new BannedException());

        assertThat(circuitBreaker.getState()).isEqualTo(OPEN);
        assertThat(circuitBreaker.tryAcquirePermission()).isFalse();
    }

    @Test
    void shouldOpenWhenTheResultAsksToWaitForLongMaxValueSeconds() {
        CircuitBreaker circuitBreaker = CircuitBreaker.of("testName", CircuitBreakerConfig.custom()
            .transitionOnResult(ifFailedWith(BannedException.class)
                .thenOpenFor(e -> Duration.ofSeconds(Long.MAX_VALUE)))
            .build());

        circuitBreaker.onError(0, TimeUnit.NANOSECONDS, new BannedException());

        assertThat(circuitBreaker.getState()).isEqualTo(OPEN);
        assertThat(circuitBreaker.tryAcquirePermission()).isFalse();
    }

    @Test
    void shouldOpenWhenAskedToWaitForever() {
        CircuitBreaker circuitBreaker = CircuitBreaker.ofDefaults("testName");

        circuitBreaker.transitionToOpenStateFor(ChronoUnit.FOREVER.getDuration());

        assertThat(circuitBreaker.getState()).isEqualTo(OPEN);
        assertThat(circuitBreaker.tryAcquirePermission()).isFalse();
    }

    @Test
    void shouldScheduleTheLongestDelayWhenAWaitOfForeverIsAutomatic() {
        SchedulerFactory schedulerFactory = mock(SchedulerFactory.class);
        ScheduledExecutorService scheduler = mock(ScheduledExecutorService.class);
        given(schedulerFactory.getScheduler()).willReturn(scheduler);
        CircuitBreaker circuitBreaker = new CircuitBreakerStateMachine("testName",
            CircuitBreakerConfig.custom().automaticTransitionFromOpenToHalfOpenEnabled(true).build(),
            schedulerFactory);

        circuitBreaker.transitionToOpenStateUntil(Instant.MAX);

        assertThat(circuitBreaker.getState()).isEqualTo(OPEN);
        then(scheduler).should()
            .schedule(any(Runnable.class), eq(Long.MAX_VALUE), eq(TimeUnit.MILLISECONDS));
    }
}
