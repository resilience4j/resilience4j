/*
 * Copyright 2026 Julien Hoarau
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
package io.github.resilience4j.reactor.circuitbreaker.operator;

import io.github.resilience4j.circuitbreaker.CallNotPermittedException;
import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import io.github.resilience4j.circuitbreaker.CircuitBreakerPermit;
import io.github.resilience4j.test.HelloWorldService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import reactor.core.publisher.Mono;
import reactor.test.StepVerifier;

import java.io.IOException;
import java.time.Duration;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.fail;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.BDDMockito.given;
import static org.mockito.BDDMockito.then;
import static org.mockito.Mockito.*;

class MonoCircuitBreakerTest {

    private CircuitBreaker circuitBreaker;
    private HelloWorldService helloWorldService;

    @BeforeEach
    void setUp() {
        circuitBreaker = mock(CircuitBreaker.class, RETURNS_DEEP_STUBS);
        helloWorldService = mock(HelloWorldService.class);
    }

    @Test
    void cancellationReleasesThePermitAcquiredForThisSubscription() {
        CircuitBreakerPermit permit = mock(CircuitBreakerPermit.class);
        given(circuitBreaker.tryAcquirePermit()).willReturn(permit);

        StepVerifier.create(Mono.never().transformDeferred(CircuitBreakerOperator.of(circuitBreaker)))
            .thenCancel()
            .verify();

        then(permit).should().releasePermission();
        then(circuitBreaker).should(never()).releasePermission();
    }

    @Test
    void shouldSubscribeToMonoJust() {
        given(circuitBreaker.tryAcquirePermit()).willReturn(circuitBreaker);
        given(helloWorldService.returnHelloWorld()).willReturn("Hello World");
        given(circuitBreaker.getCurrentTimestamp()).willReturn(System.nanoTime());
        given(circuitBreaker.getTimestampUnit()).willReturn(TimeUnit.NANOSECONDS);

        StepVerifier.create(
            Mono.just(helloWorldService.returnHelloWorld())
                .transformDeferred(CircuitBreakerOperator.of(circuitBreaker)))
            .expectNext("Hello World")
            .verifyComplete();

        then(helloWorldService).should().returnHelloWorld();
        verify(circuitBreaker, times(1)).onResult(anyLong(), any(TimeUnit.class), any(String.class));
        verify(circuitBreaker, never())
            .onError(anyLong(), any(TimeUnit.class), any(Throwable.class));
    }

    @Test
    void shouldSubscribeToMonoFromCallable() {
        given(circuitBreaker.tryAcquirePermit()).willReturn(circuitBreaker);
        given(helloWorldService.returnHelloWorld()).willReturn("Hello World");
        given(circuitBreaker.getCurrentTimestamp()).willReturn(System.nanoTime());
        given(circuitBreaker.getTimestampUnit()).willReturn(TimeUnit.NANOSECONDS);

        StepVerifier.create(
            Mono.fromCallable(() -> helloWorldService.returnHelloWorld())
                .transformDeferred(CircuitBreakerOperator.of(circuitBreaker)))
            .expectNext("Hello World")
            .verifyComplete();

        then(helloWorldService).should().returnHelloWorld();
        verify(circuitBreaker, times(1)).onResult(anyLong(), any(TimeUnit.class), any(String.class));
        verify(circuitBreaker, never())
            .onError(anyLong(), any(TimeUnit.class), any(Throwable.class));
    }

    @Test
    void shouldSubscribeToMonoFromCallableMultipleTimes() {
        given(circuitBreaker.tryAcquirePermit()).willReturn(circuitBreaker);
        given(helloWorldService.returnHelloWorld()).willReturn("Hello World");
        given(circuitBreaker.getCurrentTimestamp()).willReturn(System.nanoTime());
        given(circuitBreaker.getTimestampUnit()).willReturn(TimeUnit.NANOSECONDS);

        StepVerifier.create(
            Mono.fromCallable(() -> helloWorldService.returnHelloWorld())
                .transformDeferred(CircuitBreakerOperator.of(circuitBreaker))
                .repeat(2))
            .expectNext("Hello World")
            .expectNext("Hello World")
            .expectNext("Hello World")
            .verifyComplete();

        then(helloWorldService).should(times(3)).returnHelloWorld();
        verify(circuitBreaker, times(3)).onResult(anyLong(), any(TimeUnit.class), any(String.class));
        verify(circuitBreaker, never())
            .onError(anyLong(), any(TimeUnit.class), any(Throwable.class));
    }

    @Test
    void emptyMonoShouldBeSuccessful() {
        given(circuitBreaker.tryAcquirePermit()).willReturn(circuitBreaker);
        given(circuitBreaker.getCurrentTimestamp()).willReturn(System.nanoTime());
        given(circuitBreaker.getTimestampUnit()).willReturn(TimeUnit.NANOSECONDS);

        StepVerifier.create(
            Mono.empty()
                .transformDeferred(CircuitBreakerOperator.of(circuitBreaker)))
            .verifyComplete();

        verify(circuitBreaker, times(1)).onSuccess(anyLong(), any(TimeUnit.class));
        verify(circuitBreaker, never())
            .onError(anyLong(), any(TimeUnit.class), any(Throwable.class));
    }

    @Test
    void shouldPropagateError() {
        given(circuitBreaker.tryAcquirePermit()).willReturn(circuitBreaker);
        given(circuitBreaker.getCurrentTimestamp()).willReturn(System.nanoTime());
        given(circuitBreaker.getTimestampUnit()).willReturn(TimeUnit.NANOSECONDS);

        StepVerifier.create(
            Mono.error(new IOException("BAM!"))
                .transformDeferred(CircuitBreakerOperator.of(circuitBreaker)))
            .expectError(IOException.class)
            .verify(Duration.ofSeconds(1));

        verify(circuitBreaker, times(1))
            .onError(anyLong(), any(TimeUnit.class), any(IOException.class));
        verify(circuitBreaker, never()).onSuccess(anyLong(), any(TimeUnit.class));
    }

    @Test
    void shouldEmitCallNotPermittedExceptionEvenWhenErrorDuringSubscribe() {
        given(circuitBreaker.tryAcquirePermit()).willReturn(null);

        StepVerifier.create(
            Mono.error(new IOException("BAM!"))
                .transformDeferred(CircuitBreakerOperator.of(circuitBreaker)))
            .expectError(CallNotPermittedException.class)
            .verify(Duration.ofSeconds(1));

        verify(circuitBreaker, never())
            .onError(anyLong(), any(TimeUnit.class), any(Throwable.class));
        verify(circuitBreaker, never()).onSuccess(anyLong(), any(TimeUnit.class));
    }

    @Test
    void shouldEmitErrorWithCircuitBreakerOpenException() {
        given(circuitBreaker.tryAcquirePermit()).willReturn(null);

        StepVerifier.create(
            Mono.just("Event")
                .transformDeferred(CircuitBreakerOperator.of(circuitBreaker)))
            .expectError(CallNotPermittedException.class)
            .verify(Duration.ofSeconds(1));

        verify(circuitBreaker, never())
            .onError(anyLong(), any(TimeUnit.class), any(Throwable.class));
        verify(circuitBreaker, never()).onSuccess(anyLong(), any(TimeUnit.class));
    }

    @Test
    void shouldReleasePermissionOnCancel() {
        given(circuitBreaker.tryAcquirePermit()).willReturn(circuitBreaker);

        StepVerifier.create(
            Mono.just("Event")
                .delayElement(Duration.ofDays(1))
                .transformDeferred(CircuitBreakerOperator.of(circuitBreaker)))
            .expectSubscription()
            .thenCancel()
            .verify();

        verify(circuitBreaker, times(1)).releasePermission();
        verify(circuitBreaker, never())
            .onError(anyLong(), any(TimeUnit.class), any(Throwable.class));
        verify(circuitBreaker, never()).onSuccess(anyLong(), any(TimeUnit.class));
    }

    @Test
    void shouldNotSubscribeToMonoFromCallable() {
        given(circuitBreaker.tryAcquirePermit()).willReturn(null);
        given(helloWorldService.returnHelloWorld()).willReturn("Hello World");

        StepVerifier.create(
            Mono.fromCallable(() -> helloWorldService.returnHelloWorld())
                .flatMap(Mono::just)
                .transformDeferred(CircuitBreakerOperator.of(circuitBreaker)))
            .expectError(CallNotPermittedException.class)
            .verify();

        then(helloWorldService).should(never()).returnHelloWorld();
        verify(circuitBreaker, never()).onSuccess(anyLong(), any(TimeUnit.class));
        verify(circuitBreaker, never())
            .onError(anyLong(), any(TimeUnit.class), any(Throwable.class));
    }

    @Test
    void shouldRecordSuccessWhenUsingToFuture() {
        given(circuitBreaker.tryAcquirePermit()).willReturn(circuitBreaker);

        try {
            Mono.just("Event")
                .transformDeferred(CircuitBreakerOperator.of(circuitBreaker))
                .toFuture()
                .get();

        } catch (InterruptedException | ExecutionException e) {
            fail("Unexpected exception: " + e);
        }
    }
}
