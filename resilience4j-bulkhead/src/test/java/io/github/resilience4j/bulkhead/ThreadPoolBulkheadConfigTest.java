/*
 *
 *  Copyright 2026 Robert Winkler, Lucas Lech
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
package io.github.resilience4j.bulkhead;

import io.github.resilience4j.core.ContextPropagator;
import org.assertj.core.api.Assertions;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.List;
import java.util.Optional;
import java.util.function.Consumer;
import java.util.function.Supplier;
import java.util.stream.Collectors;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ThreadPoolBulkheadConfigTest {

    @Test
    void buildCustom() {
        int maxThreadPoolSize = 20;
        int coreThreadPoolSize = 2;
        long maxWait = 555;
        int queueCapacity = 50;

        ThreadPoolBulkheadConfig config = ThreadPoolBulkheadConfig.custom()
            .maxThreadPoolSize(maxThreadPoolSize)
            .coreThreadPoolSize(coreThreadPoolSize)
            .queueCapacity(queueCapacity)
            .keepAliveDuration(Duration.ofMillis(maxWait))
            .build();

        assertThat(config).isNotNull();
        assertThat(config.getMaxThreadPoolSize()).isEqualTo(maxThreadPoolSize);
        assertThat(config.getCoreThreadPoolSize()).isEqualTo(coreThreadPoolSize);
        Assertions.assertThat(config.getKeepAliveDuration()).hasMillis(maxWait);
        assertThat(config.getQueueCapacity()).isEqualTo(queueCapacity);
        assertThat(config.getContextPropagator()).isEmpty();

    }

    @Test
    void createFromBaseConfig() {
        int maxThreadPoolSize = 20;
        int coreThreadPoolSize = 2;
        long maxWait = 555;
        int queueCapacity = 50;

        ThreadPoolBulkheadConfig config = ThreadPoolBulkheadConfig
            .from(ThreadPoolBulkheadConfig.custom().build())
            .maxThreadPoolSize(maxThreadPoolSize)
            .coreThreadPoolSize(coreThreadPoolSize)
            .queueCapacity(queueCapacity)
            .keepAliveDuration(Duration.ofMillis(maxWait))
            .build();

        assertThat(config).isNotNull();
        assertThat(config.getMaxThreadPoolSize()).isEqualTo(maxThreadPoolSize);
        assertThat(config.getCoreThreadPoolSize()).isEqualTo(coreThreadPoolSize);
        Assertions.assertThat(config.getKeepAliveDuration()).hasMillis(maxWait);
        assertThat(config.getQueueCapacity()).isEqualTo(queueCapacity);
        assertThat(config.getContextPropagator()).isEmpty();
    }

    @Test
    void buildWithIllegalMaxThreadPoolSize() {
        assertThatThrownBy(() -> ThreadPoolBulkheadConfig.custom().maxThreadPoolSize(-1).build())
            .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void buildWithIllegalCoreThreadPoolSize() {
        assertThatThrownBy(() -> ThreadPoolBulkheadConfig.custom().coreThreadPoolSize(-1).build())
            .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void buildWithIllegalMaxWait() {
        assertThatThrownBy(() -> ThreadPoolBulkheadConfig.custom().keepAliveDuration(Duration.ofMillis(-1)).build())
            .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void buildWithIllegalQueueCapacity() {
        assertThatThrownBy(() -> ThreadPoolBulkheadConfig.custom().queueCapacity(-1).build())
            .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void buildWithIllegalMaxCoreThreads() {
        assertThatThrownBy(() -> ThreadPoolBulkheadConfig.custom().maxThreadPoolSize(1).coreThreadPoolSize(2).build())
            .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void contextPropagatorConfig() {

        ThreadPoolBulkheadConfig config = ThreadPoolBulkheadConfig
            .custom()
            .contextPropagator(TestCtxPropagator.class)
            .build();

        assertThat(config).isNotNull();
        assertThat(config.getContextPropagator()).isNotNull();
        assertThat(config.getContextPropagator()).hasSize(1);
        assertThat(config.getContextPropagator().get(0).getClass()).isEqualTo(TestCtxPropagator.class);
    }

    @Test
    void contextPropagatorConfigDefault() {

        int maxThreadPoolSize = 20;
        int coreThreadPoolSize = 2;
        long maxWait = 555;
        int queueCapacity = 50;

        ThreadPoolBulkheadConfig config = ThreadPoolBulkheadConfig.custom()
            .maxThreadPoolSize(maxThreadPoolSize)
            .coreThreadPoolSize(coreThreadPoolSize)
            .queueCapacity(queueCapacity)
            .keepAliveDuration(Duration.ofMillis(maxWait))
            .build();

        assertThat(config).isNotNull();
        assertThat(config.getContextPropagator()).isNotNull();
        assertThat(config.getContextPropagator()).isEmpty();
    }

    @Test
    void contextPropagatorSetAsBean() {

        int maxThreadPoolSize = 20;
        int coreThreadPoolSize = 2;
        long maxWait = 555;
        int queueCapacity = 50;

        ThreadPoolBulkheadConfig config = ThreadPoolBulkheadConfig.custom()
            .maxThreadPoolSize(maxThreadPoolSize)
            .coreThreadPoolSize(coreThreadPoolSize)
            .queueCapacity(queueCapacity)
            .keepAliveDuration(Duration.ofMillis(maxWait))
            .contextPropagator(new TestCtxPropagator())
            .build();

        assertThat(config).isNotNull();
        assertThat(config.getContextPropagator()).isNotNull();
        assertThat(config.getContextPropagator()).hasSize(1);
        assertThat(config.getContextPropagator().get(0).getClass()).isEqualTo(TestCtxPropagator.class);
    }

    @Test
    void contextPropagatorSetAsBeanOverrideSetAsClass() {

        int maxThreadPoolSize = 20;
        int coreThreadPoolSize = 2;
        long maxWait = 555;
        int queueCapacity = 50;

        ThreadPoolBulkheadConfig config = ThreadPoolBulkheadConfig.custom()
            .maxThreadPoolSize(maxThreadPoolSize)
            .coreThreadPoolSize(coreThreadPoolSize)
            .queueCapacity(queueCapacity)
            .keepAliveDuration(Duration.ofMillis(maxWait))
            .contextPropagator(TestCtxPropagator2.class)
            //this should override TestCtxPropagator2 context propagator
            .contextPropagator(new TestCtxPropagator())
            .build();

        assertThat(config).isNotNull();
        assertThat(config.getContextPropagator()).isNotNull();
        assertThat(config.getContextPropagator()).hasSize(2);
        List<Class<? extends ContextPropagator>> ctxPropagators = config.getContextPropagator()
            .stream().map(ct -> ct.getClass()).collect(Collectors.toList());
        assertThat(ctxPropagators).containsExactlyInAnyOrder(TestCtxPropagator.class, TestCtxPropagator2.class);

    }

    @Test
    void testToString() {
        int maxThreadPoolSize = 20;
        int coreThreadPoolSize = 2;
        long maxWait = 555;
        int queueCapacity = 50;

        ThreadPoolBulkheadConfig config = ThreadPoolBulkheadConfig.custom()
            .maxThreadPoolSize(maxThreadPoolSize)
            .coreThreadPoolSize(coreThreadPoolSize)
            .queueCapacity(queueCapacity)
            .keepAliveDuration(Duration.ofMillis(maxWait))
            .writableStackTraceEnabled(false)
            .contextPropagator(TestCtxPropagator2.class)
            .build();

        String result = config.toString();
        assertThat(result)
                .startsWith("ThreadPoolBulkheadConfig{")
                .contains("maxThreadPoolSize=20")
                .contains("coreThreadPoolSize=2")
                .contains("queueCapacity=50")
                .contains("keepAliveDuration=PT0.555S")
                .contains("writableStackTraceEnabled=false")
                .contains("contextPropagators=[io.github.resilience4j.bulkhead.ThreadPoolBulkheadConfigTest$TestCtxPropagator2")
                .endsWith("}");
    }

    @Test
    void fromShouldNotMutateBaseConfig() {
        ThreadPoolBulkheadConfig baseConfig = ThreadPoolBulkheadConfig.custom()
            .maxThreadPoolSize(4)
            .coreThreadPoolSize(2)
            .queueCapacity(10)
            .build();

        ThreadPoolBulkheadConfig derivedConfig = ThreadPoolBulkheadConfig.from(baseConfig)
            .maxThreadPoolSize(20)
            .coreThreadPoolSize(8)
            .queueCapacity(50)
            .build();

        // derivedConfig must be a different instance
        assertThat(derivedConfig).isNotSameAs(baseConfig);

        // base config must remain unchanged
        assertThat(baseConfig.getMaxThreadPoolSize()).isEqualTo(4);
        assertThat(baseConfig.getCoreThreadPoolSize()).isEqualTo(2);
        assertThat(baseConfig.getQueueCapacity()).isEqualTo(10);

        // derived config must have the new values
        assertThat(derivedConfig.getMaxThreadPoolSize()).isEqualTo(20);
        assertThat(derivedConfig.getCoreThreadPoolSize()).isEqualTo(8);
        assertThat(derivedConfig.getQueueCapacity()).isEqualTo(50);
    }

    @Test
    void fromShouldCopyAllFields() {
        Duration keepAlive = Duration.ofSeconds(30);
        ThreadPoolBulkheadConfig baseConfig = ThreadPoolBulkheadConfig.custom()
            .maxThreadPoolSize(10)
            .coreThreadPoolSize(5)
            .queueCapacity(20)
            .keepAliveDuration(keepAlive)
            .writableStackTraceEnabled(false)
            .build();

        ThreadPoolBulkheadConfig derivedConfig = ThreadPoolBulkheadConfig.from(baseConfig)
            .maxThreadPoolSize(50)
            .build();

        // All fields except maxThreadPoolSize should be copied from base
        assertThat(derivedConfig.getCoreThreadPoolSize()).isEqualTo(5);
        assertThat(derivedConfig.getQueueCapacity()).isEqualTo(20);
        assertThat(derivedConfig.getKeepAliveDuration()).isEqualTo(keepAlive);
        assertThat(derivedConfig.isWritableStackTraceEnabled()).isFalse();
    }

    @Test
    void buildShouldReturnANewConfigEachTime() {
        ThreadPoolBulkheadConfig.Builder builder = ThreadPoolBulkheadConfig.custom()
            .maxThreadPoolSize(2)
            .coreThreadPoolSize(1)
            .contextPropagator(new TestCtxPropagator());
        ThreadPoolBulkheadConfig first = builder.build();

        ThreadPoolBulkheadConfig second = builder.maxThreadPoolSize(8).build();

        assertThat(second).isNotSameAs(first);
        // the first config must not pick up changes made to the builder after it was built
        assertThat(first.getMaxThreadPoolSize()).isEqualTo(2);
        assertThat(second.getMaxThreadPoolSize()).isEqualTo(8);
        // and building again must not add the propagator a second time
        assertThat(first.getContextPropagator()).hasSize(1);
        assertThat(second.getContextPropagator()).hasSize(1);
    }

    @Test
    void repeatedBuildShouldNotDuplicateContextPropagatorClasses() {
        ThreadPoolBulkheadConfig.Builder builder = ThreadPoolBulkheadConfig.custom()
            .contextPropagator(TestCtxPropagator2.class);

        ThreadPoolBulkheadConfig first = builder.build();
        ThreadPoolBulkheadConfig second = builder.build();

        assertThat(first.getContextPropagator()).hasSize(1);
        assertThat(second.getContextPropagator()).hasSize(1);
    }

    @Test
    void repeatedBuildFromBaseShouldStillAppendToTheBasePropagators() {
        ThreadPoolBulkheadConfig baseConfig = ThreadPoolBulkheadConfig.custom()
            .contextPropagator(TestCtxPropagator2.class)
            .build();
        ThreadPoolBulkheadConfig.Builder builder = ThreadPoolBulkheadConfig.from(baseConfig)
            .contextPropagator(new TestCtxPropagator());

        ThreadPoolBulkheadConfig first = builder.build();
        ThreadPoolBulkheadConfig second = builder.build();

        for (ThreadPoolBulkheadConfig config : List.of(first, second)) {
            assertThat(config.getContextPropagator())
                .extracting(propagator -> (Object) propagator.getClass())
                .containsExactly(TestCtxPropagator2.class, TestCtxPropagator.class);
        }
        assertThat(baseConfig.getContextPropagator()).hasSize(1);
    }

    @Test
    void failedBuildShouldNotChangeTheNextBuild() {
        ThreadPoolBulkheadConfig.Builder builder = ThreadPoolBulkheadConfig.custom()
            .maxThreadPoolSize(1)
            .coreThreadPoolSize(2)
            .contextPropagator(new TestCtxPropagator());
        assertThatThrownBy(builder::build).isInstanceOf(IllegalArgumentException.class);

        ThreadPoolBulkheadConfig config = builder.maxThreadPoolSize(4).build();

        assertThat(config.getMaxThreadPoolSize()).isEqualTo(4);
        assertThat(config.getContextPropagator()).hasSize(1);
    }

    public static class TestCtxPropagator implements ContextPropagator<Object> {

        @Override
        public Supplier<Optional<Object>> retrieve() {
            return null;
        }

        @Override
        public Consumer<Optional<Object>> copy() {
            return null;
        }

        @Override
        public Consumer<Optional<Object>> clear() {
            return null;
        }
    }

    public static class TestCtxPropagator2 implements ContextPropagator<Object> {

        @Override
        public Supplier<Optional<Object>> retrieve() {
            return null;
        }

        @Override
        public Consumer<Optional<Object>> copy() {
            return null;
        }

        @Override
        public Consumer<Optional<Object>> clear() {
            return null;
        }
    }

}
