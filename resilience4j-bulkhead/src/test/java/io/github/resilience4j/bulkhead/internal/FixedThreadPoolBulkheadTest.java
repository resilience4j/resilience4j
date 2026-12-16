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
package io.github.resilience4j.bulkhead.internal;


import io.github.resilience4j.bulkhead.ThreadPoolBulkhead;
import io.github.resilience4j.bulkhead.ThreadPoolBulkheadConfig;
import io.github.resilience4j.core.ContextPropagator;
import io.github.resilience4j.core.registry.EntryAddedEvent;
import io.github.resilience4j.core.registry.EntryRemovedEvent;
import io.github.resilience4j.core.registry.EntryReplacedEvent;
import io.github.resilience4j.core.registry.InMemoryRegistryStore;
import io.github.resilience4j.core.registry.RegistryEventConsumer;
import io.github.resilience4j.test.TestContextPropagators;
import io.github.resilience4j.test.TestContextPropagators.TestThreadLocalContextPropagatorWithHolder.TestThreadLocalContextHolder;
import org.assertj.core.api.AssertionsForClassTypes;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;

import static org.awaitility.Awaitility.await;
import static org.assertj.core.api.Assertions.assertThat;

class FixedThreadPoolBulkheadTest {

    private ThreadPoolBulkhead bulkhead;
    private FixedThreadPoolBulkhead fixedThreadPoolBulkhead;

    @BeforeEach
    void setUp() {
        ThreadPoolBulkheadConfig config = ThreadPoolBulkheadConfig.custom()
            .maxThreadPoolSize(2)
            .coreThreadPoolSize(1)
            .queueCapacity(10)
            .contextPropagator(TestContextPropagators.TestThreadLocalContextPropagatorWithHolder.class)
            .keepAliveDuration(Duration.ofMillis(10))
            .build();
        bulkhead = ThreadPoolBulkhead.of("test", config);
        fixedThreadPoolBulkhead = new FixedThreadPoolBulkhead("testPool", config);
    }

    @Test
    void supplierThreadLocalContextPropagator() {

        TestThreadLocalContextHolder.put("ValueShouldCrossThreadBoundary");

        CompletableFuture<Object> future = fixedThreadPoolBulkhead
            .submit(() -> TestThreadLocalContextHolder.get().orElse(null));

        await().atMost(5, TimeUnit.SECONDS).untilAsserted(() ->
            assertThat(future).isCompletedWithValue("ValueShouldCrossThreadBoundary"));
    }

    @Test
    void runnableThreadLocalContextPropagator() {

        TestThreadLocalContextHolder.put("ValueShouldCrossThreadBoundary");
        AtomicReference<String> reference = new AtomicReference<>();

        fixedThreadPoolBulkhead
            .submit(() -> reference.set((String) TestThreadLocalContextHolder.get().orElse(null)));

        await().atMost(5, TimeUnit.SECONDS).untilAsserted(() ->
            assertThat(reference).hasValue("ValueShouldCrossThreadBoundary"));
    }

    @Test
    void supplierThreadLocalContextPropagatorToFallback() {
        TestThreadLocalContextHolder.put("ValueShouldCrossThreadBoundary");
        CountDownLatch fallbackAttached = new CountDownLatch(1);
        AtomicReference<Thread> fallbackThread = new AtomicReference<>();

        CompletableFuture<Object> future = fixedThreadPoolBulkhead
            .submit(() -> {
                fallbackAttached.await();
                throw new IllegalStateException();
            })
            .exceptionally(throwable -> {
                fallbackThread.set(Thread.currentThread());
                return TestThreadLocalContextHolder.get().orElse(null);
            });
        fallbackAttached.countDown();

        await().atMost(5, TimeUnit.SECONDS).untilAsserted(() ->
            assertThat(future).isCompletedWithValue("ValueShouldCrossThreadBoundary"));
        assertThatPoolThreadContextIsCleared(fallbackThread.get());
    }

    @Test
    void runnableThreadLocalContextPropagatorToFallback() {
        TestThreadLocalContextHolder.put("ValueShouldCrossThreadBoundary");
        CountDownLatch fallbackAttached = new CountDownLatch(1);
        AtomicReference<Thread> fallbackThread = new AtomicReference<>();
        AtomicReference<String> reference = new AtomicReference<>();

        fixedThreadPoolBulkhead
            .submit((Runnable) () -> {
                try {
                    fallbackAttached.await();
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
                throw new IllegalStateException();
            })
            .exceptionally(throwable -> {
                fallbackThread.set(Thread.currentThread());
                reference.set((String) TestThreadLocalContextHolder.get().orElse(null));
                return null;
            });
        fallbackAttached.countDown();

        await().atMost(5, TimeUnit.SECONDS).untilAsserted(() ->
            assertThat(reference).hasValue("ValueShouldCrossThreadBoundary"));
        assertThatPoolThreadContextIsCleared(fallbackThread.get());
    }

    @Test
    void failingContextPropagatorCompletesExceptionally() {
        ThreadPoolBulkheadConfig config = ThreadPoolBulkheadConfig.custom()
            .contextPropagator(new ContextPropagator.EmptyContextPropagator<Object>() {
                @Override
                public Consumer<Optional<Object>> copy() {
                    return value -> {
                        throw new IllegalStateException();
                    };
                }
            })
            .build();
        FixedThreadPoolBulkhead failingBulkhead = new FixedThreadPoolBulkhead("failingPropagator", config);

        CompletableFuture<Object> future = failingBulkhead.submit(() -> "Hello world");

        assertThat(future)
            .failsWithin(5, TimeUnit.SECONDS)
            .withThrowableOfType(ExecutionException.class)
            .havingCause()
            .isInstanceOf(IllegalStateException.class);
    }

    @Test
    void testToString() {
        String result = bulkhead.toString();

        assertThat(result).isEqualTo("FixedThreadPoolBulkhead 'test'");
    }

    @Test
    void customSettings() {
        assertThat(bulkhead.getBulkheadConfig().getMaxThreadPoolSize()).isEqualTo(2);
        assertThat(bulkhead.getBulkheadConfig().getQueueCapacity()).isEqualTo(10);
        assertThat(bulkhead.getBulkheadConfig().getCoreThreadPoolSize()).isOne();
        assertThat(bulkhead.getBulkheadConfig().getKeepAliveDuration())
            .isEqualTo(Duration.ofMillis(10));
    }

    @Test
    void createWithDefaults() {
        ThreadPoolBulkhead bulkhead = ThreadPoolBulkhead.ofDefaults("test");

        assertThat(bulkhead).isNotNull();
        assertThat(bulkhead.getBulkheadConfig()).isNotNull();
        assertThat(bulkhead.getBulkheadConfig().getMaxThreadPoolSize())
            .isEqualTo(ThreadPoolBulkheadConfig.DEFAULT_MAX_THREAD_POOL_SIZE);
        assertThat(bulkhead.getBulkheadConfig().getCoreThreadPoolSize())
            .isEqualTo(ThreadPoolBulkheadConfig.DEFAULT_CORE_THREAD_POOL_SIZE);
        assertThat(bulkhead.getBulkheadConfig().getQueueCapacity())
            .isEqualTo(ThreadPoolBulkheadConfig.DEFAULT_QUEUE_CAPACITY);
    }

    @Test
    void shouldCreateThreadPoolBulkheadRegistryWithRegistryStore() {
        RegistryEventConsumer<ThreadPoolBulkhead> registryEventConsumer = getNoOpsRegistryEventConsumer();
        List<RegistryEventConsumer<ThreadPoolBulkhead>> registryEventConsumers = new ArrayList<>();
        registryEventConsumers.add(registryEventConsumer);
        Map<String, ThreadPoolBulkheadConfig> configs = new HashMap<>();
        final ThreadPoolBulkheadConfig defaultConfig = ThreadPoolBulkheadConfig.ofDefaults();
        configs.put("default", defaultConfig);
        final InMemoryThreadPoolBulkheadRegistry inMemoryThreadPoolBulkheadRegistry =
            new InMemoryThreadPoolBulkheadRegistry(configs, registryEventConsumers,
                Map.of("Tag1", "Tag1Value"), new InMemoryRegistryStore<>());

        AssertionsForClassTypes.assertThat(inMemoryThreadPoolBulkheadRegistry).isNotNull();
        AssertionsForClassTypes.assertThat(inMemoryThreadPoolBulkheadRegistry.getDefaultConfig()).isEqualTo(defaultConfig);
        AssertionsForClassTypes.assertThat(inMemoryThreadPoolBulkheadRegistry.getConfiguration("testNotFound")).isEmpty();
        inMemoryThreadPoolBulkheadRegistry.addConfiguration("testConfig", defaultConfig);
        AssertionsForClassTypes.assertThat(inMemoryThreadPoolBulkheadRegistry.getConfiguration("testConfig")).isNotNull();
    }

    private void assertThatPoolThreadContextIsCleared(Thread poolThread) {
        TestThreadLocalContextHolder.clear();
        AtomicReference<Thread> probeThread = new AtomicReference<>();

        CompletableFuture<Object> future = fixedThreadPoolBulkhead
            .submit(() -> {
                probeThread.set(Thread.currentThread());
                return TestThreadLocalContextHolder.get().orElse(null);
            });

        await().atMost(5, TimeUnit.SECONDS).untilAsserted(() ->
            assertThat(future).isCompletedWithValue(null));
        assertThat(probeThread).hasValue(poolThread);
    }

    private RegistryEventConsumer<ThreadPoolBulkhead> getNoOpsRegistryEventConsumer() {
        return new RegistryEventConsumer<ThreadPoolBulkhead>() {
            @Override
            public void onEntryAddedEvent(EntryAddedEvent<ThreadPoolBulkhead> entryAddedEvent) {
            }
            @Override
            public void onEntryRemovedEvent(EntryRemovedEvent<ThreadPoolBulkhead> entryRemoveEvent) {
            }
            @Override
            public void onEntryReplacedEvent(EntryReplacedEvent<ThreadPoolBulkhead> entryReplacedEvent) {
            }
        };
    }
}
