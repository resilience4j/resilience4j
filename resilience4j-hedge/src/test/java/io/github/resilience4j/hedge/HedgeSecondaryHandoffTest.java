/*
 * Copyright 2026 kanghyun.yang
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
package io.github.resilience4j.hedge;

import io.github.resilience4j.core.ThreadModeExtension;
import io.github.resilience4j.core.ThreadType;
import io.github.resilience4j.hedge.internal.HedgeImpl;
import io.github.resilience4j.test.TestContextPropagators.TestThreadLocalContextPropagator;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.TestTemplate;
import org.junit.jupiter.api.extension.ExtendWith;
import org.slf4j.MDC;

import java.lang.reflect.Field;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ScheduledThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Verifies the hand-off from the hedge timer to the Hedge's own executor. The
 * timers share one process-wide scheduler in platform mode, so the secondary
 * call must not run on the timer thread.
 */
@ExtendWith(ThreadModeExtension.class)
class HedgeSecondaryHandoffTest {

    private static final Duration HEDGE_DELAY = Duration.ofMillis(10);

    private final CountDownLatch release = new CountDownLatch(1);
    private final List<Hedge> hedges = new ArrayList<>();

    private final ThreadLocal<String> threadLocal = new ThreadLocal<>();

    @AfterEach
    void tearDown() {
        release.countDown();
        hedges.forEach(Hedge::close);
        threadLocal.remove();
        MDC.clear();
    }

    @TestTemplate
    void blockingSecondarySupplierShouldNotDelayTimersOfOtherHedges(ThreadType threadType)
        throws Exception {
        int blockedCalls = Runtime.getRuntime().availableProcessors();
        Hedge blockingHedge = newHedge(blockedCalls);
        CountDownLatch secondariesStarted = new CountDownLatch(blockedCalls);
        for (int i = 0; i < blockedCalls; i++) {
            AtomicInteger calls = new AtomicInteger();
            blockingHedge.decorateCompletionStage(() -> {
                if (calls.getAndIncrement() == 0) {
                    return new CompletableFuture<String>();
                }
                secondariesStarted.countDown();
                awaitRelease();
                return CompletableFuture.completedFuture("blocked");
            }).get();
        }
        assertThat(secondariesStarted.await(5, TimeUnit.SECONDS)).isTrue();
        Hedge otherHedge = newHedge(1);
        AtomicInteger otherCalls = new AtomicInteger();

        CompletableFuture<String> otherResult = otherHedge.decorateCompletionStage(() ->
            otherCalls.getAndIncrement() == 0
                ? new CompletableFuture<String>()
                : CompletableFuture.completedFuture("secondary"))
            .get().toCompletableFuture();

        assertThat(otherResult.get(5, TimeUnit.SECONDS)).isEqualTo("secondary");
    }

    @TestTemplate
    void queuedSecondaryShouldNotStartAfterPrimaryHasCompleted(ThreadType threadType)
        throws Exception {
        Hedge hedge = newHedge(1);
        occupyTheOnlyExecutorThread(hedge);
        CompletableFuture<String> primary = new CompletableFuture<>();
        AtomicInteger calls = new AtomicInteger();
        CompletableFuture<String> result = hedge.decorateCompletionStage(() ->
            calls.getAndIncrement() == 0
                ? primary
                : CompletableFuture.completedFuture("secondary"))
            .get().toCompletableFuture();
        ScheduledThreadPoolExecutor executor = hedgeExecutor(hedge);
        awaitQueuedTask(executor);

        primary.complete("primary");
        release.countDown();
        executor.submit(() -> { }).get(5, TimeUnit.SECONDS);

        assertThat(result.get(5, TimeUnit.SECONDS)).isEqualTo("primary");
        assertThat(calls).hasValue(1);
    }

    @TestTemplate
    void secondarySupplierShouldSeeCallerContextAndMdc(ThreadType threadType) throws Exception {
        Hedge hedge = Hedge.of(HedgeConfig.custom()
            .preconfiguredDuration(HEDGE_DELAY)
            .withContextPropagators(new TestThreadLocalContextPropagator(threadLocal))
            .build());
        hedges.add(hedge);
        threadLocal.set("caller-context");
        MDC.put("requestId", "caller-mdc");
        AtomicInteger calls = new AtomicInteger();
        AtomicReference<String> secondaryContext = new AtomicReference<>();
        AtomicReference<String> secondaryMdc = new AtomicReference<>();

        CompletableFuture<String> result = hedge.decorateCompletionStage(() -> {
            if (calls.getAndIncrement() == 0) {
                return new CompletableFuture<String>();
            }
            secondaryContext.set(threadLocal.get());
            secondaryMdc.set(MDC.get("requestId"));
            return CompletableFuture.completedFuture("secondary");
        }).get().toCompletableFuture();

        assertThat(result.get(5, TimeUnit.SECONDS)).isEqualTo("secondary");
        assertThat(secondaryContext).hasValue("caller-context");
        assertThat(secondaryMdc).hasValue("caller-mdc");
    }

    private void occupyTheOnlyExecutorThread(Hedge hedge) throws Exception {
        CountDownLatch blockerStarted = new CountDownLatch(1);
        AtomicInteger blockerCalls = new AtomicInteger();
        hedge.decorateCompletionStage(() -> {
            if (blockerCalls.getAndIncrement() == 0) {
                return new CompletableFuture<String>();
            }
            blockerStarted.countDown();
            awaitRelease();
            return CompletableFuture.completedFuture("blocked");
        }).get();
        assertThat(blockerStarted.await(5, TimeUnit.SECONDS)).isTrue();
    }

    private static ScheduledThreadPoolExecutor hedgeExecutor(Hedge hedge) throws Exception {
        Field field = HedgeImpl.class.getDeclaredField("configuredHedgeExecutor");
        field.setAccessible(true);
        return (ScheduledThreadPoolExecutor) field.get(hedge);
    }

    private static void awaitQueuedTask(ScheduledThreadPoolExecutor executor) throws Exception {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
        while (executor.getQueue().isEmpty()) {
            assertThat(System.nanoTime()).as("hedge timer hand-off queued").isLessThan(deadline);
            Thread.sleep(1);
        }
    }

    private Hedge newHedge(int maxConcurrency) {
        Hedge hedge = Hedge.of(HedgeConfig.custom()
            .preconfiguredDuration(HEDGE_DELAY)
            .withMaxConcurrency(maxConcurrency)
            .build());
        hedges.add(hedge);
        return hedge;
    }

    private void awaitRelease() {
        try {
            release.await(30, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
