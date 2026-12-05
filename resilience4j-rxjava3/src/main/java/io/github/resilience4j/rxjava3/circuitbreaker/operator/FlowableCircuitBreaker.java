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
import io.github.resilience4j.rxjava3.AbstractSubscriber;
import io.reactivex.rxjava3.core.Flowable;
import io.reactivex.rxjava3.internal.subscriptions.EmptySubscription;
import org.reactivestreams.Publisher;
import org.reactivestreams.Subscriber;

import java.util.Objects;

import static io.github.resilience4j.circuitbreaker.CallNotPermittedException.createCallNotPermittedException;
import static java.util.Objects.requireNonNull;

class FlowableCircuitBreaker<T> extends Flowable<T> {

    private final CircuitBreaker circuitBreaker;
    private final Publisher<T> upstream;

    FlowableCircuitBreaker(Publisher<T> upstream, CircuitBreaker circuitBreaker) {
        this.circuitBreaker = requireNonNull(circuitBreaker);
        this.upstream = Objects.requireNonNull(upstream, "source is null");
    }

    @Override
    protected void subscribeActual(Subscriber<? super T> downstream) {
        CircuitBreakerPermit permit = circuitBreaker.tryAcquirePermit();
        if (permit != null) {
            upstream.subscribe(new CircuitBreakerSubscriber(downstream, permit));
        } else {
            downstream.onSubscribe(EmptySubscription.INSTANCE);
            downstream.onError(createCallNotPermittedException(circuitBreaker));
        }
    }

    class CircuitBreakerSubscriber extends AbstractSubscriber<T> {

        private final CircuitBreakerPermit permit;
        private final long start;

        CircuitBreakerSubscriber(Subscriber<? super T> downstreamSubscriber, CircuitBreakerPermit permit) {
            super(downstreamSubscriber);
            this.permit = permit;
            this.start = circuitBreaker.getCurrentTimestamp();
        }

        @Override
        public void hookOnError(Throwable t) {
            permit.onError(circuitBreaker.getCurrentTimestamp() - start, circuitBreaker.getTimestampUnit(), t);
        }

        @Override
        public void hookOnComplete() {
            permit.onSuccess(circuitBreaker.getCurrentTimestamp() - start, circuitBreaker.getTimestampUnit());
        }

        @Override
        public void hookOnCancel() {
            if (eventWasEmitted.get()) {
                permit.onSuccess(circuitBreaker.getCurrentTimestamp() - start, circuitBreaker.getTimestampUnit());
            } else {
                permit.releasePermission();
            }
        }
    }

}
