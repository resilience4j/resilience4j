package io.github.resilience4j.springboot3.thread.autoconfigure;

import io.github.resilience4j.springboot3.bulkhead.autoconfigure.BulkheadAutoConfiguration;
import io.github.resilience4j.springboot3.circuitbreaker.autoconfigure.CircuitBreakerAutoConfiguration;
import io.github.resilience4j.springboot3.ratelimiter.autoconfigure.RateLimiterAutoConfiguration;
import io.github.resilience4j.springboot3.retry.autoconfigure.RetryAutoConfiguration;
import io.github.resilience4j.springboot3.timelimiter.autoconfigure.TimeLimiterAutoConfiguration;
import io.github.resilience4j.core.ThreadType;
import org.springframework.beans.factory.config.BeanFactoryPostProcessor;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.context.annotation.Bean;
import org.springframework.core.env.Environment;

/**
 * Auto-configuration that propagates the {@code resilience4j.thread.type} property defined in
 * {@code application.yml} (or other Spring property sources) to the JVM system properties so that
 * {@link io.github.resilience4j.core.ExecutorServiceFactory} can pick it up at startup.
 *
 * <p>Supported values: {@code virtual} or {@code platform} (default).</p>
 *
 * <p>This configuration is activated iff the property {@code resilience4j.thread.type} is present.
 * If the system property is already set (e.g. via JVM arg) it is left untouched so that
 * command-line options win over Spring configuration.</p>
 *
 * <p>The value is copied by a {@link BeanFactoryPostProcessor}, which runs before any singleton
 * is created. A bean with {@code @Retry} or {@code @TimeLimiter} methods can create the aspects
 * before this auto-configuration is instantiated, so a copy in a constructor is too late.</p>
 * 
 * @author kanghyun.yang
 * @since 3.0.0
 */
@AutoConfiguration(before = {
    CircuitBreakerAutoConfiguration.class,
    RateLimiterAutoConfiguration.class,
    BulkheadAutoConfiguration.class,
    RetryAutoConfiguration.class,
    TimeLimiterAutoConfiguration.class
})
@EnableConfigurationProperties(ThreadTypeProperties.class)
@ConditionalOnProperty(prefix = "resilience4j.thread", name = "type")
public class Resilience4jThreadAutoConfiguration {

    private static final String THREAD_TYPE_PROPERTY = "resilience4j.thread.type";

    /**
     * Copies {@code resilience4j.thread.type} from the Spring environment to the JVM system
     * properties before any singleton is created. An existing system property is kept.
     *
     * @param environment the Spring environment that holds the thread type
     * @return the post-processor that copies the thread type
     */
    @Bean
    public static BeanFactoryPostProcessor resilience4jThreadTypePropagator(Environment environment) {
        return beanFactory -> {
            if (System.getProperty(THREAD_TYPE_PROPERTY) == null) {
                Binder.get(environment).bind(THREAD_TYPE_PROPERTY, ThreadType.class)
                    .ifBound(threadType -> System.setProperty(THREAD_TYPE_PROPERTY, threadType.toString()));
            }
        };
    }
}
