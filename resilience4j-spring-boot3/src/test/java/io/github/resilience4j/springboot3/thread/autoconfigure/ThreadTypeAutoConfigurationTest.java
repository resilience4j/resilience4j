/*
 * Copyright 2026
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
package io.github.resilience4j.springboot3.thread.autoconfigure;

import io.github.resilience4j.core.ThreadType;
import io.github.resilience4j.retry.annotation.Retry;
import io.github.resilience4j.spring6.retry.configure.RetryAspect;
import io.github.resilience4j.spring6.timelimiter.configure.TimeLimiterAspect;
import io.github.resilience4j.springboot3.retry.autoconfigure.RetryAutoConfiguration;
import io.github.resilience4j.springboot3.timelimiter.autoconfigure.TimeLimiterAutoConfiguration;
import io.github.resilience4j.timelimiter.annotation.TimeLimiter;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.aop.support.AopUtils;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.autoconfigure.aop.AopAutoConfiguration;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

import java.lang.reflect.Field;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;

class ThreadTypeAutoConfigurationTest {

    private final ApplicationContextRunner contextRunner = new ApplicationContextRunner()
        .withConfiguration(AutoConfigurations.of(Resilience4jThreadAutoConfiguration.class));

    private String originalThreadType;

    @BeforeEach
    void setUp() {
        originalThreadType = System.getProperty("resilience4j.thread.type");
        System.clearProperty("resilience4j.thread.type");
    }

    @AfterEach
    void tearDown() {
        if (originalThreadType != null) {
            System.setProperty("resilience4j.thread.type", originalThreadType);
        } else {
            System.clearProperty("resilience4j.thread.type");
        }
    }

    @Test
    void registersBeanWhenPropertyIsVirtual() {
        contextRunner
            .withPropertyValues("resilience4j.thread.type=virtual")
            .run(context ->
                assertThat(context).hasSingleBean(Resilience4jThreadAutoConfiguration.class)
            );
    }

    @Test
    void doesNotRegisterBeanWhenPropertyNotSpecified() {
        contextRunner
            .withPropertyValues("randomProperty=value")
            .run(context ->
                assertThat(context).doesNotHaveBean(Resilience4jThreadAutoConfiguration.class)
            );
    }

    @Test
    void systemPropertyIsPropagatedFromSpringProperty() {
        contextRunner
            .withPropertyValues("resilience4j.thread.type=virtual")
            .run(context -> {
                assertThat(context).hasSingleBean(Resilience4jThreadAutoConfiguration.class);
                assertThat(System.getProperty("resilience4j.thread.type"))
                    .isEqualTo(ThreadType.VIRTUAL.toString());
            });
    }

    @Test
    void existingSystemPropertyIsNotOverwritten() {
        System.setProperty("resilience4j.thread.type", ThreadType.PLATFORM.toString());

        contextRunner
            .withPropertyValues("resilience4j.thread.type=virtual")
            .run(context -> {
                assertThat(context).hasSingleBean(Resilience4jThreadAutoConfiguration.class);
                // The system property should remain PLATFORM (not overwritten by Spring)
                assertThat(System.getProperty("resilience4j.thread.type"))
                    .isEqualTo(ThreadType.PLATFORM.toString());
            });
    }

    @Test
    void threadTypePropertiesBindingIsCorrect() {
        contextRunner
            .withPropertyValues("resilience4j.thread.type=virtual")
            .run(context -> {
                assertThat(context).hasSingleBean(ThreadTypeProperties.class);
                ThreadTypeProperties properties = context.getBean(ThreadTypeProperties.class);
                assertThat(properties.getType()).isEqualTo(ThreadType.VIRTUAL);
            });
    }

    @Test
    void aspectFallbackSchedulersUseVirtualThreadsWhenAnnotatedBeanIsCreatedFirst() {
        // The user bean is registered before the auto-configurations, like a scanned @Service.
        new ApplicationContextRunner()
            .withUserConfiguration(AnnotatedService.class)
            .withConfiguration(AutoConfigurations.of(
                AopAutoConfiguration.class,
                RetryAutoConfiguration.class,
                TimeLimiterAutoConfiguration.class,
                Resilience4jThreadAutoConfiguration.class))
            .withPropertyValues("resilience4j.thread.type=virtual")
            .run(context -> {
                assertThat(AopUtils.isAopProxy(context.getBean(AnnotatedService.class))).isTrue();

                Thread retryThread = workerThread(
                    context.getBean(RetryAspect.class), "retryExecutorService");
                Thread timeLimiterThread = workerThread(
                    context.getBean(TimeLimiterAspect.class), "timeLimiterExecutorService");

                assertThat(retryThread.getName()).startsWith("RetryAspect-vthread-");
                assertThat(retryThread.isVirtual()).isTrue();
                assertThat(timeLimiterThread.getName()).startsWith("TimeLimiterAspect-vthread-");
                assertThat(timeLimiterThread.isVirtual()).isTrue();
            });
    }

    private static Thread workerThread(Object aspect, String executorFieldName) throws Exception {
        Field field = aspect.getClass().getDeclaredField(executorFieldName);
        field.setAccessible(true);
        ScheduledExecutorService executor = (ScheduledExecutorService) field.get(aspect);
        return executor.submit(Thread::currentThread).get(5, TimeUnit.SECONDS);
    }

    static class AnnotatedService {

        @Retry(name = "threadTypeTest")
        @TimeLimiter(name = "threadTypeTest")
        public CompletableFuture<String> call() {
            return CompletableFuture.completedFuture("ok");
        }
    }
}
