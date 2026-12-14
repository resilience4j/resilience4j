/*
 * Copyright 2019 Robert Winkler
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *        http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
package io.github.resilience4j.rxjava3.circuitbreaker.operator;

import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import io.github.resilience4j.circuitbreaker.CircuitBreakerPermit;
import io.github.resilience4j.rxjava3.AbstractObserver;
import io.reactivex.rxjava3.core.Observable;
import io.reactivex.rxjava3.core.Observer;
import io.reactivex.rxjava3.internal.disposables.EmptyDisposable;

import static io.github.resilience4j.circuitbreaker.CallNotPermittedException.createCallNotPermittedException;

class ObserverCircuitBreaker<T> extends Observable<T> {

    private final Observable<T> upstream;
    private final CircuitBreaker circuitBreaker;

    ObserverCircuitBreaker(Observable<T> upstream, CircuitBreaker circuitBreaker) {
        this.upstream = upstream;
        this.circuitBreaker = circuitBreaker;
    }

    @Override
    protected void subscribeActual(Observer<? super T> downstream) {
        CircuitBreakerPermit permit = circuitBreaker.tryAcquirePermit();
        if (permit != null) {
            upstream.subscribe(new CircuitBreakerObserver(downstream, permit));
        } else {
            downstream.onSubscribe(EmptyDisposable.INSTANCE);
            downstream.onError(createCallNotPermittedException(circuitBreaker));
        }
    }

    class CircuitBreakerObserver extends AbstractObserver<T> {

        private final CircuitBreakerPermit permit;
        private final long start;

        CircuitBreakerObserver(Observer<? super T> downstreamObserver, CircuitBreakerPermit permit) {
            super(downstreamObserver);
            this.permit = permit;
            this.start = circuitBreaker.getCurrentTimestamp();
        }

        @Override
        protected void hookOnError(Throwable e) {
            permit.onError(circuitBreaker.getCurrentTimestamp() - start, circuitBreaker.getTimestampUnit(), e);
        }

        @Override
        protected void hookOnComplete() {
            permit.onSuccess(circuitBreaker.getCurrentTimestamp() - start, circuitBreaker.getTimestampUnit());
        }

        @Override
        protected void hookOnCancel() {
            if (eventWasEmitted.get()) {
                permit.onSuccess(circuitBreaker.getCurrentTimestamp() - start, circuitBreaker.getTimestampUnit());
            } else {
                permit.releasePermission();
            }
        }
    }

}
