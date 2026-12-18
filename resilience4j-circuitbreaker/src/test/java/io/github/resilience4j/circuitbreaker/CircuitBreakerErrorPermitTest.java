/*
 *
 *  Copyright 2026 Robert Winkler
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
package io.github.resilience4j.circuitbreaker;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;
import static org.junit.jupiter.params.provider.Arguments.arguments;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.mock;

/**
 * A decorated call that fails with a {@link java.lang.Error} is deliberately not recorded, but
 * the permission acquired for it must still be released. Otherwise every such call consumes one
 * of the permitted calls in HALF_OPEN state, and once all of them are gone the CircuitBreaker can
 * neither permit a call nor record one, so it stays HALF_OPEN forever.
 */
class CircuitBreakerErrorPermitTest {

    @FunctionalInterface
    interface DecoratedCall {

        void invoke(CircuitBreaker circuitBreaker) throws Throwable;
    }

    static Stream<Arguments> decoratedCallsThrowingError() {
        return Stream.of(
            arguments("decorateCheckedSupplier", (DecoratedCall) circuitBreaker ->
                CircuitBreaker.decorateCheckedSupplier(circuitBreaker, () -> {
                    throw new AssertionError("boom");
                }).get()),
            arguments("decorateCheckedRunnable", (DecoratedCall) circuitBreaker ->
                CircuitBreaker.decorateCheckedRunnable(circuitBreaker, () -> {
                    throw new AssertionError("boom");
                }).run()),
            arguments("decorateCallable", (DecoratedCall) circuitBreaker ->
                CircuitBreaker.decorateCallable(circuitBreaker, () -> {
                    throw new AssertionError("boom");
                }).call()),
            arguments("decorateSupplier", (DecoratedCall) circuitBreaker ->
                CircuitBreaker.decorateSupplier(circuitBreaker, () -> {
                    throw new AssertionError("boom");
                }).get()),
            arguments("decorateConsumer", (DecoratedCall) circuitBreaker ->
                CircuitBreaker.decorateConsumer(circuitBreaker, input -> {
                    throw new AssertionError("boom");
                }).accept("input")),
            arguments("decorateCheckedConsumer", (DecoratedCall) circuitBreaker ->
                CircuitBreaker.decorateCheckedConsumer(circuitBreaker, input -> {
                    throw new AssertionError("boom");
                }).accept("input")),
            arguments("decorateRunnable", (DecoratedCall) circuitBreaker ->
                CircuitBreaker.decorateRunnable(circuitBreaker, () -> {
                    throw new AssertionError("boom");
                }).run()),
            arguments("decorateFunction", (DecoratedCall) circuitBreaker ->
                CircuitBreaker.decorateFunction(circuitBreaker, input -> {
                    throw new AssertionError("boom");
                }).apply("input")),
            arguments("decorateCheckedFunction", (DecoratedCall) circuitBreaker ->
                CircuitBreaker.decorateCheckedFunction(circuitBreaker, input -> {
                    throw new AssertionError("boom");
                }).apply("input")),
            arguments("decorateCompletionStage, supplier throws", (DecoratedCall) circuitBreaker ->
                CircuitBreaker.decorateCompletionStage(circuitBreaker, () -> {
                    throw new AssertionError("boom");
                }).get()),
            arguments("decorateFuture, supplier throws", (DecoratedCall) circuitBreaker ->
                CircuitBreaker.decorateFuture(circuitBreaker, () -> {
                    throw new AssertionError("boom");
                }).get()),
            arguments("decorateFuture, Future.get throws", (DecoratedCall) circuitBreaker ->
                CircuitBreaker.decorateFuture(circuitBreaker, CircuitBreakerErrorPermitTest::futureThrowingError)
                    .get().get()),
            arguments("decorateFuture, Future.get with timeout throws", (DecoratedCall) circuitBreaker ->
                CircuitBreaker.decorateFuture(circuitBreaker, CircuitBreakerErrorPermitTest::futureThrowingError)
                    .get().get(1, TimeUnit.SECONDS))
        );
    }

    static Stream<Arguments> decoratedCallsRecordingAResult() {
        return Stream.of(
            arguments("decorateCheckedSupplier", (DecoratedCall) circuitBreaker ->
                CircuitBreaker.decorateCheckedSupplier(circuitBreaker, () -> "ok").get()),
            arguments("decorateCallable", (DecoratedCall) circuitBreaker ->
                CircuitBreaker.decorateCallable(circuitBreaker, () -> "ok").call()),
            arguments("decorateSupplier", (DecoratedCall) circuitBreaker ->
                CircuitBreaker.decorateSupplier(circuitBreaker, () -> "ok").get()),
            arguments("decorateFunction", (DecoratedCall) circuitBreaker ->
                CircuitBreaker.decorateFunction(circuitBreaker, input -> "ok").apply("input")),
            arguments("decorateCheckedFunction", (DecoratedCall) circuitBreaker ->
                CircuitBreaker.decorateCheckedFunction(circuitBreaker, input -> "ok").apply("input"))
        );
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("decoratedCallsThrowingError")
    void shouldReleaseHalfOpenPermitWithoutRecordingWhenCallThrowsError(String decorator, DecoratedCall call) {
        CircuitBreaker circuitBreaker = halfOpenCircuitBreakerWithOnePermittedCall();

        Throwable thrown = catchThrowable(() -> call.invoke(circuitBreaker));

        assertThat(thrown).isInstanceOf(AssertionError.class).hasMessage("boom");
        assertThatPermissionWasReleasedOnceAndNothingWasRecorded(circuitBreaker);
    }

    @Test
    void shouldReleaseHalfOpenPermitWithoutRecordingWhenCompletionStageFailsWithError() {
        CircuitBreaker circuitBreaker = halfOpenCircuitBreakerWithOnePermittedCall();
        AssertionError error = new AssertionError("boom");
        Supplier<CompletionStage<String>> decorated = CircuitBreaker
            .decorateCompletionStage(circuitBreaker, () -> CompletableFuture.failedFuture(error));

        CompletionStage<String> stage = decorated.get();

        assertThat(stage.toCompletableFuture()).isCompletedExceptionally();
        assertThat(catchThrowable(() -> stage.toCompletableFuture().join())).hasCause(error);
        assertThatPermissionWasReleasedOnceAndNothingWasRecorded(circuitBreaker);
    }

    @Test
    void shouldReleaseHalfOpenPermitWithoutRecordingWhenCheckedSupplierThrowsThrowable() {
        CircuitBreaker circuitBreaker = halfOpenCircuitBreakerWithOnePermittedCall();
        Throwable throwable = new Throwable("boom");

        Throwable thrown = catchThrowable(() -> CircuitBreaker.decorateCheckedSupplier(circuitBreaker, () -> {
            throw throwable;
        }).get());

        assertThat(thrown).isSameAs(throwable);
        assertThatPermissionWasReleasedOnceAndNothingWasRecorded(circuitBreaker);
    }

    @Test
    void shouldReleaseHalfOpenPermitOnlyOnceWhenFutureGetIsRepeated() throws Exception {
        CircuitBreaker circuitBreaker = halfOpenCircuitBreakerWithOnePermittedCall();
        Future<String> decorated = CircuitBreaker
            .decorateFuture(circuitBreaker, CircuitBreakerErrorPermitTest::futureThrowingError).get();

        Throwable firstGet = catchThrowable(decorated::get);
        Throwable secondGet = catchThrowable(() -> decorated.get(1, TimeUnit.SECONDS));

        assertThat(firstGet).isInstanceOf(AssertionError.class).hasMessage("boom");
        assertThat(secondGet).isInstanceOf(AssertionError.class).hasMessage("boom");
        assertThatPermissionWasReleasedOnceAndNothingWasRecorded(circuitBreaker);
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("decoratedCallsRecordingAResult")
    void shouldNotReleasePermitOfRecordedCallWhenTransitionOnResultThrowsError(String decorator, DecoratedCall call) {
        CircuitBreaker circuitBreaker = CircuitBreaker.of("test", CircuitBreakerConfig.custom()
            .permittedNumberOfCallsInHalfOpenState(2)
            .transitionOnResult(result -> {
                throw new AssertionError("boom");
            })
            .build());
        circuitBreaker.transitionToOpenState();
        circuitBreaker.transitionToHalfOpenState();

        Throwable thrown = catchThrowable(() -> call.invoke(circuitBreaker));

        assertThat(thrown).isInstanceOf(AssertionError.class).hasMessage("boom");
        assertThat(circuitBreaker.getState()).isEqualTo(CircuitBreaker.State.HALF_OPEN);
        assertThat(circuitBreaker.getMetrics().getNumberOfBufferedCalls()).isEqualTo(1);
        assertThat(circuitBreaker.tryAcquirePermission()).isTrue();
        assertThat(circuitBreaker.tryAcquirePermission()).isFalse();
    }

    @Test
    void shouldStillLeaveHalfOpenStateAfterCallsFailedWithError() {
        CircuitBreaker circuitBreaker = halfOpenCircuitBreakerWithOnePermittedCall();
        Supplier<String> failingWithError = CircuitBreaker.decorateSupplier(circuitBreaker, () -> {
            throw new AssertionError("boom");
        });
        Supplier<String> succeeding = CircuitBreaker.decorateSupplier(circuitBreaker, () -> "ok");
        Throwable firstError = catchThrowable(failingWithError::get);
        Throwable secondError = catchThrowable(failingWithError::get);

        String result = succeeding.get();

        assertThat(firstError).isInstanceOf(AssertionError.class).hasMessage("boom");
        assertThat(secondError).isInstanceOf(AssertionError.class).hasMessage("boom");
        assertThat(result).isEqualTo("ok");
        assertThat(circuitBreaker.getState()).isEqualTo(CircuitBreaker.State.CLOSED);
    }

    private static CircuitBreaker halfOpenCircuitBreakerWithOnePermittedCall() {
        CircuitBreaker circuitBreaker = CircuitBreaker.of("test", CircuitBreakerConfig.custom()
            .permittedNumberOfCallsInHalfOpenState(1)
            .build());
        circuitBreaker.transitionToOpenState();
        circuitBreaker.transitionToHalfOpenState();
        return circuitBreaker;
    }

    private static void assertThatPermissionWasReleasedOnceAndNothingWasRecorded(CircuitBreaker circuitBreaker) {
        assertThat(circuitBreaker.getState()).isEqualTo(CircuitBreaker.State.HALF_OPEN);
        assertThat(circuitBreaker.getMetrics().getNumberOfBufferedCalls()).isZero();
        assertThat(circuitBreaker.tryAcquirePermission()).isTrue();
        assertThat(circuitBreaker.tryAcquirePermission()).isFalse();
    }

    @SuppressWarnings("unchecked")
    private static Future<String> futureThrowingError() {
        Future<String> future = mock(Future.class);
        try {
            given(future.get()).willThrow(new AssertionError("boom"));
            given(future.get(anyLong(), any(TimeUnit.class))).willThrow(new AssertionError("boom"));
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
        return future;
    }
}
