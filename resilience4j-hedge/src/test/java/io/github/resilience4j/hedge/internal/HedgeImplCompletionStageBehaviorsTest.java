/*
 *
 *  Copyright 2026: Matthew Sandoz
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
package io.github.resilience4j.hedge.internal;

import io.github.resilience4j.core.ContextAwareScheduledThreadPoolExecutor;
import io.github.resilience4j.core.ContextPropagator;
import io.github.resilience4j.core.metrics.Snapshot;
import io.github.resilience4j.hedge.Hedge;
import io.github.resilience4j.hedge.HedgeConfig;
import io.github.resilience4j.hedge.event.HedgeEvent;
import io.github.resilience4j.test.TestContextPropagators;
import org.junit.jupiter.api.Test;
import org.slf4j.Logger;

import java.time.Duration;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ScheduledThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Supplier;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.fail;
import static org.mockito.BDDMockito.then;
import static org.mockito.Mockito.mock;


class HedgeImplCompletionStageBehaviorsTest {

    private static final Duration FIFTY_MILLIS = Duration.ofMillis(50);
    private static final String PRIMARY = "Primary";
    private static final String HEDGED = "Hedged";
    private static final int FAST_SPEED = 10;
    private static final int SLOW_SPEED = 200;
    private static final String PRIMARY_EXCEPTION_MESSAGE = "Primary threw an exception";
    private static final String HEDGE_EXCEPTION_MESSAGE = "Hedge threw an exception";
    private static final RuntimeException HEDGE_RUNTIME_EXCEPTION = new RuntimeException(HEDGE_EXCEPTION_MESSAGE);
    private static final RuntimeException PRIMARY_RUNTIME_EXCEPTION = new RuntimeException(PRIMARY_EXCEPTION_MESSAGE);
    private static final HedgeBehaviorSpecification FAST_PRIMARY_SUCCESS = new HedgeBehaviorSpecification(FAST_SPEED, PRIMARY, null);
    private static final HedgeBehaviorSpecification FAST_PRIMARY_FAILURE = new HedgeBehaviorSpecification(FAST_SPEED, PRIMARY, PRIMARY_RUNTIME_EXCEPTION);
    private static final HedgeBehaviorSpecification FAST_HEDGE_SUCCESS = new HedgeBehaviorSpecification(FAST_SPEED, HEDGED, null);
    private static final HedgeBehaviorSpecification FAST_HEDGE_FAILURE = new HedgeBehaviorSpecification(FAST_SPEED, HEDGED, HEDGE_RUNTIME_EXCEPTION);
    private static final HedgeBehaviorSpecification SLOW_PRIMARY_SUCCESS = new HedgeBehaviorSpecification(SLOW_SPEED, PRIMARY, null);
    private static final HedgeBehaviorSpecification SLOW_PRIMARY_FAILURE = new HedgeBehaviorSpecification(SLOW_SPEED, PRIMARY, PRIMARY_RUNTIME_EXCEPTION);
    private static final HedgeBehaviorSpecification SLOW_HEDGE_SUCCESS = new HedgeBehaviorSpecification(SLOW_SPEED, HEDGED, null);
    private static final HedgeBehaviorSpecification SLOW_HEDGE_FAILURE = new HedgeBehaviorSpecification(SLOW_SPEED, HEDGED, HEDGE_RUNTIME_EXCEPTION);
    private final Logger logger = mock(Logger.class);
    private static final ThreadLocal<String> threadLocal = ThreadLocal.withInitial(() -> "UNINITIALIZED");

    @Test
    void shouldUsePropagatorsCorrectly() {
        HedgeBehaviorSpecification[] hedgeBehaviorSpecifications = {SLOW_PRIMARY_SUCCESS, FAST_HEDGE_SUCCESS};
        ContextPropagator propagator = new TestContextPropagators.TestThreadLocalContextPropagator(threadLocal);
        HedgeConfig config = HedgeConfig
            .custom()
            .preconfiguredDuration(FIFTY_MILLIS)
            .withContextPropagators(propagator)
            .build();
        threadLocal.set("LOCAL CONTEXT IS NOW SET");
        //   If the standard ScheduledThreadPoolExecutor is used to execute the code,
        //   the propagators don't have any context to propagate because it is already
        //   lost from the driver thread to the primary executor. Switch the executors in the next two lines.
        //        ScheduledThreadPoolExecutor executor = new ScheduledThreadPoolExecutor(10);
        ScheduledThreadPoolExecutor executor = ContextAwareScheduledThreadPoolExecutor.newScheduledThreadPool().contextPropagators(propagator).corePoolSize(10).build();
        Supplier<CompletableFuture<String>> futureSupplier = hedgingCompletionStage(hedgeBehaviorSpecifications, executor);
        Hedge hedge = Hedge.of(config);
        hedge.getEventPublisher().onSecondarySuccess(
            event -> logger.info(event.getEventType().toString())
        );
        CompletableFuture<String> hedged = (CompletableFuture<String>) hedge.decorateCompletionStage(futureSupplier).get();
    }


    @Test
    void shouldLearnTheTimeOfAPrimaryThatLosesTheRace() throws Exception {
        Hedge hedge = Hedge.of(HedgeConfig.custom().averagePlusAmountDuration(0, false, 10).build());
        ControlledCall call = new ControlledCall(hedge);
        call.hedgedCallWins();
        assertThat(primaryTimes(hedge).getTotalNumberOfCalls()).isZero();

        Thread.sleep(20);
        long completedBefore = System.nanoTime();
        call.primary.complete(PRIMARY);
        long completedAfter = System.nanoTime();

        // On master a primary that loses the race is never recorded.
        Snapshot times = primaryTimes(hedge);
        assertThat(times.getTotalNumberOfCalls()).isOne();
        assertThat(times.getTotalDuration().toMillis())
            .isBetween(millis(completedBefore - call.startedAfter), millis(completedAfter - call.startedBefore));
    }

    @Test
    void shouldRecordEachPrimaryOnceWhoeverWins() throws Exception {
        Hedge hedge = Hedge.of(HedgeConfig.custom().averagePlusAmountDuration(0, false, 10).build());
        ControlledCall primaryWins = new ControlledCall(hedge);
        primaryWins.primary.complete(PRIMARY);
        assertThat(primaryWins.result.get(5, TimeUnit.SECONDS)).isEqualTo(PRIMARY);
        primaryWins.hedgedCall.complete(HEDGED);

        ControlledCall hedgedWins = new ControlledCall(hedge);
        hedgedWins.hedgedCallWins();
        hedgedWins.primary.complete(PRIMARY);

        assertThat(primaryTimes(hedge).getTotalNumberOfCalls()).isEqualTo(2);
    }

    @Test
    void shouldRecordAFailedPrimaryThatLosesTheRaceOnlyWhenMeasuringErrors() throws Exception {
        Hedge measuringErrors = Hedge.of(HedgeConfig.custom().averagePlusAmountDuration(0, true, 10).build());
        ControlledCall call = new ControlledCall(measuringErrors);
        call.hedgedCallWins();
        call.primary.completeExceptionally(PRIMARY_RUNTIME_EXCEPTION);
        assertThat(primaryTimes(measuringErrors).getTotalNumberOfCalls()).isOne();
        assertThat(primaryTimes(measuringErrors).getNumberOfFailedCalls()).isOne();

        Hedge notMeasuringErrors = Hedge.of(HedgeConfig.custom().averagePlusAmountDuration(0, false, 10).build());
        call = new ControlledCall(notMeasuringErrors);
        call.hedgedCallWins();
        call.primary.completeExceptionally(PRIMARY_RUNTIME_EXCEPTION);
        assertThat(primaryTimes(notMeasuringErrors).getTotalNumberOfCalls()).isZero();
    }

    @Test
    void shouldNotRecordAPrimaryCancelledAfterTheHedgedCallWins() throws Exception {
        Hedge hedge = Hedge.of(HedgeConfig.custom().averagePlusAmountDuration(0, true, 10).build());
        ControlledCall cancelled = new ControlledCall(hedge);
        cancelled.hedgedCallWins();
        cancelled.primary.cancel(true);

        ControlledCall cancelledInside = new ControlledCall(hedge);
        cancelledInside.hedgedCallWins();
        cancelledInside.primary.completeExceptionally(new CompletionException(new CancellationException()));
        ControlledCall finished = new ControlledCall(hedge);
        finished.hedgedCallWins();
        finished.primary.complete(PRIMARY);

        // Only the primary that finished is recorded.
        assertThat(primaryTimes(hedge).getTotalNumberOfCalls()).isOne();
        assertThat(primaryTimes(hedge).getNumberOfFailedCalls()).isZero();
    }

    @Test
    void shouldRecordAPrimaryCancelledBeforeTheHedgedCallFinishesOnceAsTheWinner() throws Exception {
        Hedge hedge = Hedge.of(HedgeConfig.custom().averagePlusAmountDuration(0, true, 10).build());
        ControlledCall call = new ControlledCall(hedge);
        call.primary.cancel(true);
        assertThat(call.result).failsWithin(5, TimeUnit.SECONDS);
        call.hedgedCall.complete(HEDGED);
        ControlledCall finished = new ControlledCall(hedge);
        finished.hedgedCallWins();
        finished.primary.complete(PRIMARY);

        // The cancelled primary decided its race as a failure and is recorded once, as before this change; the
        // primary that lost and finished is recorded once too.
        assertThat(primaryTimes(hedge).getTotalNumberOfCalls()).isEqualTo(2);
        assertThat(primaryTimes(hedge).getNumberOfFailedCalls()).isOne();
    }

    @Test
    void shouldRecordAPrimaryThatFinishedBeforeLosingWithoutWaitingForItsOtherCallbacks() throws Exception {
        Hedge hedge = Hedge.of(HedgeConfig.custom().averagePlusAmountDuration(0, false, 10).build());
        ControlledCall call = new ControlledCall(hedge);
        CountDownLatch holding = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        // A callback of the caller's on the primary future, attached after the call started. CompletableFuture runs
        // the most recently attached callback first, so it holds the completing thread before the hedge sees the
        // primary finish, and the hedged call wins although the primary is already complete.
        call.primary.thenRun(() -> await(release));
        call.primary.thenRun(holding::countDown);
        long completedBefore = System.nanoTime();
        Thread completer = new Thread(() -> call.primary.complete(PRIMARY));
        completer.start();
        try {
            assertThat(holding.await(5, TimeUnit.SECONDS)).isTrue();
            call.hedgedCallWins();
            long wonAfter = System.nanoTime();

            Snapshot times = primaryTimes(hedge);
            assertThat(times.getTotalNumberOfCalls()).isOne();
            assertThat(times.getTotalDuration().toMillis())
                .isBetween(millis(completedBefore - call.startedAfter), millis(wonAfter - call.startedBefore));
        } finally {
            release.countDown();
            completer.join(5000);
        }
        assertThat(primaryTimes(hedge).getTotalNumberOfCalls()).isOne();
    }

    /** The primary call times the hedge has learned from. */
    private static Snapshot primaryTimes(Hedge hedge) {
        return ((AverageDurationSupplier) hedge.getDurationSupplier()).metrics.getSnapshot();
    }

    private static long millis(long nanos) {
        return TimeUnit.NANOSECONDS.toMillis(nanos);
    }

    private static void await(CountDownLatch latch) {
        try {
            latch.await(5, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    /** One decorated call whose primary and hedged futures the test completes by hand. */
    private static final class ControlledCall {
        final CompletableFuture<String> primary = new CompletableFuture<>();
        final CompletableFuture<String> hedgedCall = new CompletableFuture<>();
        final CountDownLatch hedgedCallStarted = new CountDownLatch(1);
        final CompletableFuture<String> result;
        final long startedBefore;
        final long startedAfter;

        ControlledCall(Hedge hedge) {
            AtomicBoolean primaryStarted = new AtomicBoolean();
            Supplier<CompletionStage<String>> supplier = () -> {
                if (primaryStarted.compareAndSet(false, true)) {
                    return primary;
                }
                hedgedCallStarted.countDown();
                return hedgedCall;
            };
            startedBefore = System.nanoTime();
            result = hedge.decorateCompletionStage(supplier).get().toCompletableFuture();
            startedAfter = System.nanoTime();
        }

        void hedgedCallWins() throws Exception {
            assertThat(hedgedCallStarted.await(5, TimeUnit.SECONDS)).isTrue();
            hedgedCall.complete(HEDGED);
            assertThat(result.get(5, TimeUnit.SECONDS)).isEqualTo(HEDGED);
        }
    }


    @Test
    void shouldReturnHedgeSuccessOnSlowPrimarySuccessFastHedgeSuccess() throws Exception {
        HedgeBehaviorSpecification[] hedgeBehaviorSpecifications = {SLOW_PRIMARY_SUCCESS, FAST_HEDGE_SUCCESS};
        Supplier<CompletableFuture<String>> futureSupplier = hedgingCompletionStage(hedgeBehaviorSpecifications);

        Hedge hedge = Hedge.of(FIFTY_MILLIS);
        hedge.getEventPublisher().onSecondarySuccess(
            event -> logger.info(event.getEventType().toString())
        );
        hedge.getEventPublisher().onSecondaryFailure(event -> logger.info(event.getEventType().toString()));
        hedge.getEventPublisher().onPrimarySuccess(event -> logger.info(event.getEventType().toString()));
        hedge.getEventPublisher().onPrimaryFailure(event -> logger.info(event.getEventType().toString()));

        CompletableFuture<String> hedged = (CompletableFuture<String>) hedge.decorateCompletionStage(futureSupplier).get();
        assertThat(hedged.get()).isEqualTo(HEDGED);
        then(logger).should().info(HedgeEvent.Type.SECONDARY_SUCCESS.toString());

        assertThat(hedge.getMetrics().getCurrentHedgeDelay().toMillis()).isLessThan(SLOW_SPEED);
        assertThat(hedge.getMetrics().getPrimaryFailureCount()).isZero();
        assertThat(hedge.getMetrics().getPrimarySuccessCount()).isZero();
        assertThat(hedge.getMetrics().getSecondaryFailureCount()).isZero();
        assertThat(hedge.getMetrics().getSecondarySuccessCount()).isOne();
        assertThat(hedge.getMetrics().getSecondaryPoolActiveCount()).isZero();
    }

    @Test
    void slowPrimarySuccessFastHedgeFailureReturnsHedgeFailure() throws Exception {
        HedgeBehaviorSpecification[] hedgeBehaviorSpecifications = {SLOW_PRIMARY_SUCCESS, FAST_HEDGE_FAILURE};
        Supplier<CompletableFuture<String>> futureSupplier = hedgingCompletionStage(hedgeBehaviorSpecifications);

        Hedge hedge = Hedge.of(FIFTY_MILLIS);
        hedge.getEventPublisher().onSecondaryFailure(event -> logger.info(event.getEventType().toString()));
        CompletableFuture<String> hedged = (CompletableFuture<String>) hedge.decorateCompletionStage(futureSupplier).get();

        try {
            String result = hedged.get();
            fail("call should not succeed. instead returned " + result);
        } catch (ExecutionException e) {
            assertThat(e.getCause().getMessage()).isEqualTo(HEDGE_EXCEPTION_MESSAGE);
            then(logger).should().info(HedgeEvent.Type.SECONDARY_FAILURE.toString());
            assertThat(hedge.getMetrics().getCurrentHedgeDelay().toMillis()).isLessThan(SLOW_SPEED);
            assertThat(hedge.getMetrics().getPrimaryFailureCount()).isZero();
            assertThat(hedge.getMetrics().getPrimarySuccessCount()).isZero();
            assertThat(hedge.getMetrics().getSecondaryFailureCount()).isOne();
            assertThat(hedge.getMetrics().getSecondarySuccessCount()).isZero();
            assertThat(hedge.getMetrics().getSecondaryPoolActiveCount()).isZero();
        }
    }

    @Test
    void slowPrimaryFailureFastHedgeSuccessReturnsHedgeSuccess() throws Exception {
        HedgeBehaviorSpecification[] hedgeBehaviorSpecifications = {SLOW_PRIMARY_SUCCESS, FAST_HEDGE_SUCCESS};
        Supplier<CompletableFuture<String>> futureSupplier = hedgingCompletionStage(hedgeBehaviorSpecifications);

        Hedge hedge = Hedge.of(FIFTY_MILLIS);
        hedge.getEventPublisher().onSecondarySuccess(event -> logger.info(event.getEventType().toString()));
        CompletableFuture<String> hedged = (CompletableFuture<String>) hedge.decorateCompletionStage(futureSupplier).get();

        assertThat(hedged.get()).isEqualTo(HEDGED);
        then(logger).should().info(HedgeEvent.Type.SECONDARY_SUCCESS.toString());
        assertThat(hedge.getMetrics().getCurrentHedgeDelay().toMillis()).isLessThan(SLOW_SPEED);
        assertThat(hedge.getMetrics().getPrimaryFailureCount()).isZero();
        assertThat(hedge.getMetrics().getPrimarySuccessCount()).isZero();
        assertThat(hedge.getMetrics().getSecondaryFailureCount()).isZero();
        assertThat(hedge.getMetrics().getSecondarySuccessCount()).isOne();
        assertThat(hedge.getMetrics().getSecondaryPoolActiveCount()).isZero();
    }

    @Test
    void slowPrimaryFailureFastHedgeFailureReturnsHedgeFailure() throws Exception {
        HedgeBehaviorSpecification[] hedgeBehaviorSpecifications = {SLOW_PRIMARY_FAILURE, FAST_HEDGE_FAILURE};
        Supplier<CompletableFuture<String>> futureSupplier = hedgingCompletionStage(hedgeBehaviorSpecifications);

        Hedge hedge = Hedge.of(FIFTY_MILLIS);
        hedge.getEventPublisher().onSecondaryFailure(event -> logger.info(event.getEventType().toString()));
        CompletableFuture<String> hedged = (CompletableFuture<String>) hedge.decorateCompletionStage(futureSupplier).get();

        try {
            hedged.get();
            fail("call should not succeed");
        } catch (ExecutionException e) {
            assertThat(e.getCause().getMessage()).isEqualTo(HEDGE_EXCEPTION_MESSAGE);
            then(logger).should().info(HedgeEvent.Type.SECONDARY_FAILURE.toString());
            assertThat(hedge.getMetrics().getCurrentHedgeDelay().toMillis()).isLessThan(SLOW_SPEED);
            assertThat(hedge.getMetrics().getPrimaryFailureCount()).isZero();
            assertThat(hedge.getMetrics().getPrimarySuccessCount()).isZero();
            assertThat(hedge.getMetrics().getSecondaryFailureCount()).isOne();
            assertThat(hedge.getMetrics().getSecondarySuccessCount()).isZero();
            assertThat(hedge.getMetrics().getSecondaryPoolActiveCount()).isZero();
        }
    }

    @Test
    void slowPrimarySuccessSlowHedgeSuccessReturnsPrimarySuccess() throws Exception {
        HedgeBehaviorSpecification[] hedgeBehaviorSpecifications = {SLOW_PRIMARY_SUCCESS, SLOW_HEDGE_SUCCESS};
        Supplier<CompletableFuture<String>> futureSupplier = hedgingCompletionStage(hedgeBehaviorSpecifications);

        Hedge hedge = Hedge.of(FIFTY_MILLIS);
        hedge.getEventPublisher().onPrimarySuccess(event -> logger.info(event.getEventType().toString()));
        CompletableFuture<String> hedged = (CompletableFuture<String>) hedge.decorateCompletionStage(futureSupplier).get();

        assertThat(hedged.get()).isEqualTo(PRIMARY);
        then(logger).should().info(HedgeEvent.Type.PRIMARY_SUCCESS.toString());
        assertThat(hedge.getMetrics().getCurrentHedgeDelay().toMillis()).isLessThan(SLOW_SPEED);
        assertThat(hedge.getMetrics().getPrimaryFailureCount()).isZero();
        assertThat(hedge.getMetrics().getPrimarySuccessCount()).isOne();
        assertThat(hedge.getMetrics().getSecondaryFailureCount()).isZero();
        assertThat(hedge.getMetrics().getSecondarySuccessCount()).isZero();
        assertThat(hedge.getMetrics().getSecondaryPoolActiveCount()).isZero();
    }

    @Test
    void slowPrimarySuccessSlowHedgeFailureReturnsPrimarySuccess() throws Exception {
        HedgeBehaviorSpecification[] hedgeBehaviorSpecifications = {SLOW_PRIMARY_SUCCESS, SLOW_HEDGE_FAILURE};
        Supplier<CompletableFuture<String>> futureSupplier = hedgingCompletionStage(hedgeBehaviorSpecifications);

        Hedge hedge = Hedge.of(FIFTY_MILLIS);
        hedge.getEventPublisher().onPrimarySuccess(event -> logger.info(event.getEventType().toString()));
        CompletableFuture<String> hedged = (CompletableFuture<String>) hedge.decorateCompletionStage(futureSupplier).get();

        assertThat(hedged.get()).isEqualTo(PRIMARY);
        then(logger).should().info(HedgeEvent.Type.PRIMARY_SUCCESS.toString());
        assertThat(hedge.getMetrics().getCurrentHedgeDelay().toMillis()).isLessThan(SLOW_SPEED);
        assertThat(hedge.getMetrics().getPrimaryFailureCount()).isZero();
        assertThat(hedge.getMetrics().getPrimarySuccessCount()).isOne();
        assertThat(hedge.getMetrics().getSecondaryFailureCount()).isZero();
        assertThat(hedge.getMetrics().getSecondarySuccessCount()).isZero();
        assertThat(hedge.getMetrics().getSecondaryPoolActiveCount()).isZero();
    }

    @Test
    void slowPrimaryFailureSlowHedgeSuccessReturnsPrimaryFailure() throws Exception {
        HedgeBehaviorSpecification[] hedgeBehaviorSpecifications = {SLOW_PRIMARY_FAILURE, SLOW_HEDGE_SUCCESS};
        Supplier<CompletableFuture<String>> futureSupplier = hedgingCompletionStage(hedgeBehaviorSpecifications);

        Hedge hedge = Hedge.of(FIFTY_MILLIS);
        hedge.getEventPublisher().onPrimaryFailure(event -> logger.info(event.getEventType().toString()));
        CompletableFuture<String> hedged = (CompletableFuture<String>) hedge.decorateCompletionStage(futureSupplier).get();

        try {
            hedged.get();
            fail("call should not succeed");
        } catch (ExecutionException e) {
            assertThat(e.getCause().getMessage()).isEqualTo(PRIMARY_EXCEPTION_MESSAGE);
            then(logger).should().info(HedgeEvent.Type.PRIMARY_FAILURE.toString());
            assertThat(hedge.getMetrics().getCurrentHedgeDelay().toMillis()).isLessThan(SLOW_SPEED);
            assertThat(hedge.getMetrics().getPrimaryFailureCount()).isOne();
            assertThat(hedge.getMetrics().getPrimarySuccessCount()).isZero();
            assertThat(hedge.getMetrics().getSecondaryFailureCount()).isZero();
            assertThat(hedge.getMetrics().getSecondarySuccessCount()).isZero();
            assertThat(hedge.getMetrics().getSecondaryPoolActiveCount()).isZero();
        }
    }

    @Test
    void slowPrimaryFailureSlowHedgeFailureReturnsPrimaryFailure() throws Exception {
        HedgeBehaviorSpecification[] hedgeBehaviorSpecifications = {SLOW_PRIMARY_FAILURE, SLOW_HEDGE_FAILURE};
        Supplier<CompletableFuture<String>> futureSupplier = hedgingCompletionStage(hedgeBehaviorSpecifications);

        Hedge hedge = Hedge.of(FIFTY_MILLIS);
        hedge.getEventPublisher().onPrimaryFailure(event -> logger.info(event.getEventType().toString()));
        CompletableFuture<String> hedged = (CompletableFuture<String>) hedge.decorateCompletionStage(futureSupplier).get();

        try {
            hedged.get();
            fail("call should not succeed");
        } catch (ExecutionException e) {
            assertThat(e.getCause().getMessage()).isEqualTo(PRIMARY_EXCEPTION_MESSAGE);
            then(logger).should().info(HedgeEvent.Type.PRIMARY_FAILURE.toString());
            assertThat(hedge.getMetrics().getCurrentHedgeDelay().toMillis()).isLessThan(SLOW_SPEED);
            assertThat(hedge.getMetrics().getPrimaryFailureCount()).isOne();
            assertThat(hedge.getMetrics().getPrimarySuccessCount()).isZero();
            assertThat(hedge.getMetrics().getSecondaryFailureCount()).isZero();
            assertThat(hedge.getMetrics().getSecondarySuccessCount()).isZero();
            assertThat(hedge.getMetrics().getSecondaryPoolActiveCount()).isZero();
        }
    }

    @Test
    void fastPrimaryFailureDoesNotHedge() throws Exception {
        HedgeBehaviorSpecification[] hedgeBehaviorSpecifications = {FAST_PRIMARY_FAILURE, FAST_HEDGE_SUCCESS};
        Supplier<CompletableFuture<String>> futureSupplier = hedgingCompletionStage(hedgeBehaviorSpecifications);

        Hedge hedge = Hedge.of(FIFTY_MILLIS);
        hedge.getEventPublisher().onPrimaryFailure(event -> logger.info(event.getEventType().toString()));
        CompletableFuture<String> hedged = (CompletableFuture<String>) hedge.decorateCompletionStage(futureSupplier).get();

        try {
            hedged.get();
            fail("call should not succeed");
        } catch (ExecutionException e) {
            assertThat(e.getCause().getMessage()).isEqualTo(PRIMARY_EXCEPTION_MESSAGE);
            then(logger).should().info(HedgeEvent.Type.PRIMARY_FAILURE.toString());
            assertThat(hedge.getMetrics().getCurrentHedgeDelay().toMillis()).isLessThan(SLOW_SPEED);
            assertThat(hedge.getMetrics().getPrimaryFailureCount()).isOne();
            assertThat(hedge.getMetrics().getPrimarySuccessCount()).isZero();
            assertThat(hedge.getMetrics().getSecondaryFailureCount()).isZero();
            assertThat(hedge.getMetrics().getSecondarySuccessCount()).isZero();
            assertThat(hedge.getMetrics().getSecondaryPoolActiveCount()).isZero();
        }
    }

    @Test
    void fastPrimarySuccessDoesNotHedge() throws Exception {
        HedgeBehaviorSpecification[] hedgeBehaviorSpecifications = {FAST_PRIMARY_SUCCESS, FAST_HEDGE_SUCCESS};
        Hedge hedge = Hedge.of(FIFTY_MILLIS);
        hedge.getEventPublisher().onPrimarySuccess(event -> logger.info(event.getEventType().toString()));
        Supplier<CompletableFuture<String>> futureSupplier = hedgingCompletionStage(hedgeBehaviorSpecifications);

        CompletableFuture<String> completableFuture = (CompletableFuture<String>) hedge.decorateCompletionStage(futureSupplier).get();

        assertThat(completableFuture.get()).isEqualTo(PRIMARY);
        then(logger).should().info(HedgeEvent.Type.PRIMARY_SUCCESS.toString());
        assertThat(hedge.getMetrics().getCurrentHedgeDelay().toMillis()).isLessThan(SLOW_SPEED);
        assertThat(hedge.getMetrics().getPrimaryFailureCount()).isZero();
        assertThat(hedge.getMetrics().getPrimarySuccessCount()).isOne();
        assertThat(hedge.getMetrics().getSecondaryFailureCount()).isZero();
        assertThat(hedge.getMetrics().getSecondarySuccessCount()).isZero();
        assertThat(hedge.getMetrics().getSecondaryPoolActiveCount()).isZero();
    }

    private Supplier<CompletableFuture<String>> hedgingCompletionStage(HedgeBehaviorSpecification[] hedgeBehaviorSpecifications) {
        AtomicInteger iterations = new AtomicInteger(0);
        return () -> CompletableFuture.supplyAsync(
            () -> {
                int iteration = iterations.getAndIncrement();
                try {
                    Thread.sleep(hedgeBehaviorSpecifications[iteration].sleep);
                } catch (InterruptedException e) {
                    //do nothing
                }
                if (hedgeBehaviorSpecifications[iteration].exception != null) {
                    throw hedgeBehaviorSpecifications[iteration].exception;
                } else {
                    return hedgeBehaviorSpecifications[iteration].result;
                }
            }
        );
    }

    /**
     * Creates a supplier of defined behaviors. The first invocation of the supplier will return the non-hedged behavior.
     * The second invocation will return the hedged behavior. This includes errors, return values and execution time.
     *
     * @param hedgeBehaviorSpecifications
     * @param executor
     * @return the supplier of the specified behaviors
     */
    private Supplier<CompletableFuture<String>> hedgingCompletionStage(HedgeBehaviorSpecification[] hedgeBehaviorSpecifications, ScheduledThreadPoolExecutor executor) {
        AtomicInteger iterations = new AtomicInteger(0);
        return () -> CompletableFuture.supplyAsync(
            () -> {
                int iteration = iterations.getAndIncrement();
                try {
                    //here you can access threadLocal's new value IF the primary executor passed it along.
                    //System.out.println("runnable thinks the threadlocal is '" + threadLocal.get() + "' for the " + hedgeBehaviorSpecifications[iteration].result);
                    Thread.sleep(hedgeBehaviorSpecifications[iteration].sleep);
                } catch (InterruptedException e) {
                    //do nothing
                }
                if (hedgeBehaviorSpecifications[iteration].exception != null) {
                    throw hedgeBehaviorSpecifications[iteration].exception;
                } else {
                    return hedgeBehaviorSpecifications[iteration].result;
                }
            },
            executor
        );
    }

    private static class HedgeBehaviorSpecification {
        final int sleep;
        final String result;
        final RuntimeException exception;

        public HedgeBehaviorSpecification(int sleep, String result, RuntimeException exception) {
            this.sleep = sleep;
            this.result = result;
            this.exception = exception;
        }
    }

}