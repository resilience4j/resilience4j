/*
 *
 *  Copyright 2026 Resilience4j contributors
 *
 * Licensed under the Apache License, Version 2.0 (the "License"); you may not use this file except
 * in compliance with the License. You may obtain a copy of the License at
 *
 * http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software distributed under the License
 * is distributed on an "AS IS" BASIS, WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express
 * or implied. See the License for the specific language governing permissions and limitations under
 * the License.
 *
 *
 */
package io.github.resilience4j.circuitbreaker;

import com.statemachinesystems.mockclock.MockClock;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.time.ZoneId;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Future;

import static java.util.concurrent.TimeUnit.MILLISECONDS;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class CircuitBreakerPermitTest {

    private final MockClock clock = MockClock.at(2026, 1, 1, 0, 0, 0, ZoneId.of("UTC"));
    private final CircuitBreaker breaker = CircuitBreaker.of("test", CircuitBreakerConfig.custom()
        .clock(clock)
        .waitDurationInOpenState(Duration.ofSeconds(1))
        .permittedNumberOfCallsInHalfOpenState(1)
        .ignoreExceptions(IllegalArgumentException.class)
        .build());

    @Test
    void ignoredCompletionReturnsPermissionOnlyToItsIssuingState() {
        CompletableFuture<String> call = new CompletableFuture<>();
        var completion = breaker.executeCompletionStage(() -> call);
        breaker.transitionToOpenState();
        breaker.transitionToHalfOpenState();
        CircuitBreakerPermit trial = breaker.acquirePermit();

        call.completeExceptionally(new IllegalArgumentException());

        assertThat(completion.toCompletableFuture()).isCompletedExceptionally();
        assertThat(breaker.tryAcquirePermit()).isNull();
        trial.onError(0, MILLISECONDS, new IllegalArgumentException());
        assertThat(breaker.tryAcquirePermit()).isNotNull();
    }

    @Test
    void cancelledFutureReturnsPermissionOnlyToItsOwnHalfOpenState() {
        breaker.transitionToOpenState();
        breaker.transitionToHalfOpenState();
        Future<String> call = breaker.decorateFuture(CompletableFuture<String>::new).get();
        breaker.transitionToOpenState();
        breaker.transitionToHalfOpenState();
        CircuitBreakerPermit trial = breaker.acquirePermit();

        call.cancel(false);
        assertThatThrownBy(call::get).isInstanceOf(CancellationException.class);

        assertThat(breaker.tryAcquirePermit()).isNull();
        trial.releasePermission();
        assertThat(breaker.tryAcquirePermit()).isNotNull();
    }

    @Test
    void throwingResultPredicateReleasesOnlyTheIssuingPermit() {
        IllegalStateException failure = new IllegalStateException("predicate failed");
        CircuitBreaker breaker = CircuitBreaker.of("predicate", CircuitBreakerConfig.custom()
            .permittedNumberOfCallsInHalfOpenState(1)
            .recordResult(result -> {
                throw failure;
            })
            .build());
        CircuitBreakerPermit earlier = breaker.acquirePermit();
        breaker.transitionToOpenState();
        breaker.transitionToHalfOpenState();
        CircuitBreakerPermit trial = breaker.acquirePermit();

        assertThatThrownBy(() -> earlier.onResult(0, MILLISECONDS, "value")).isSameAs(failure);
        assertThat(breaker.tryAcquirePermit()).isNull();

        assertThatThrownBy(() -> trial.onResult(0, MILLISECONDS, "value")).isSameAs(failure);
        assertThat(breaker.tryAcquirePermit()).isNotNull();
    }

    @Test
    void permitAcquiredWhenOpenWaitExpiresBelongsToTheNewState() {
        breaker.transitionToOpenState();
        assertThat(breaker.tryAcquirePermit()).isNull();
        clock.advanceBySeconds(2);

        CircuitBreakerPermit trial = breaker.acquirePermit();

        assertThat(breaker.getState()).isEqualTo(CircuitBreaker.State.HALF_OPEN);
        assertThat(breaker.tryAcquirePermit()).isNull();
        trial.releasePermission();
        assertThat(breaker.tryAcquirePermit()).isNotNull();
    }
}
