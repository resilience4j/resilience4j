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
package io.github.resilience4j.rxjava3.circuitbreaker.operator;

import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import io.github.resilience4j.circuitbreaker.CircuitBreakerConfig;
import io.github.resilience4j.circuitbreaker.CircuitBreakerPermit;
import io.reactivex.rxjava3.core.Completable;
import io.reactivex.rxjava3.core.Flowable;
import io.reactivex.rxjava3.core.Maybe;
import io.reactivex.rxjava3.core.Observable;
import io.reactivex.rxjava3.core.Single;
import io.reactivex.rxjava3.disposables.Disposable;
import org.junit.jupiter.api.Test;

import java.util.function.Supplier;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * A subscription cancelled after the circuit breaker moved to a later HALF_OPEN state must return
 * its permission to the state that admitted it, not to the current one (issue #2602).
 */
class CircuitBreakerOperatorPermitTest {

    private final CircuitBreaker circuitBreaker = CircuitBreaker.of("test", CircuitBreakerConfig.custom()
        .permittedNumberOfCallsInHalfOpenState(1)
        .build());

    @Test
    void cancelledSingleReturnsPermissionOnlyToItsOwnHalfOpenState() {
        assertCancellationDoesNotAddPermit(() -> Single.never()
            .compose(CircuitBreakerOperator.of(circuitBreaker))
            .subscribe(value -> { }, error -> { }));
    }

    @Test
    void cancelledMaybeReturnsPermissionOnlyToItsOwnHalfOpenState() {
        assertCancellationDoesNotAddPermit(() -> Maybe.never()
            .compose(CircuitBreakerOperator.of(circuitBreaker))
            .subscribe(value -> { }, error -> { }));
    }

    @Test
    void cancelledCompletableReturnsPermissionOnlyToItsOwnHalfOpenState() {
        assertCancellationDoesNotAddPermit(() -> Completable.never()
            .compose(CircuitBreakerOperator.of(circuitBreaker))
            .subscribe(() -> { }, error -> { }));
    }

    @Test
    void cancelledFlowableReturnsPermissionOnlyToItsOwnHalfOpenState() {
        assertCancellationDoesNotAddPermit(() -> Flowable.never()
            .compose(CircuitBreakerOperator.of(circuitBreaker))
            .subscribe(value -> { }, error -> { }));
    }

    @Test
    void cancelledObservableReturnsPermissionOnlyToItsOwnHalfOpenState() {
        assertCancellationDoesNotAddPermit(() -> Observable.never()
            .compose(CircuitBreakerOperator.of(circuitBreaker))
            .subscribe(value -> { }, error -> { }));
    }

    private void assertCancellationDoesNotAddPermit(Supplier<Disposable> subscribe) {
        circuitBreaker.transitionToOpenState();
        circuitBreaker.transitionToHalfOpenState();
        Disposable call = subscribe.get();
        circuitBreaker.transitionToOpenState();
        circuitBreaker.transitionToHalfOpenState();
        CircuitBreakerPermit trial = circuitBreaker.acquirePermit();

        call.dispose();

        assertThat(circuitBreaker.tryAcquirePermit()).isNull();
        trial.releasePermission();
        assertThat(circuitBreaker.tryAcquirePermit()).isNotNull();
    }
}
