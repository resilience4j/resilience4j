package io.github.resilience4j.retry.internal;

import io.github.resilience4j.core.JitterConfig;
import io.github.resilience4j.core.JitterStrategy;
import io.github.resilience4j.retry.Retry;
import io.github.resilience4j.retry.RetryConfig;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.concurrent.atomic.AtomicLong;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class RetryJitterTest {

    @AfterEach
    void restoreSleep() {
        RetryImpl.setSleepFunction(Thread::sleep);
    }

    @Test
    void sleptIntervalIncludesSaltedJitterMs() {
        AtomicLong slept = new AtomicLong();
        RetryImpl.setSleepFunction(slept::set);
        Retry retry = Retry.of("payment", RetryConfig.custom()
            .maxAttempts(2)
            .waitDuration(Duration.ofMillis(200))
            .jitterMs(50L)
            .build());

        assertThatThrownBy(() -> retry.executeSupplier(() -> {
            throw new IllegalStateException("down");
        })).isInstanceOf(IllegalStateException.class);

        assertThat(slept.get()).isBetween(201L, 270L);
    }

    @Test
    void asyncContextReturnsTheJitteredInterval() {
        Retry retry = Retry.of("inventory", RetryConfig.custom()
            .maxAttempts(2)
            .waitDuration(Duration.ofMillis(200))
            .jitter(JitterConfig.of(JitterStrategy.FULL).minSpread(Duration.ofMillis(20)))
            .jitterMs(50L)
            .build());

        long interval = retry.asyncContext().onError(new IllegalStateException("down"));

        assertThat(interval).isBetween(2L, 270L);
    }

    @Test
    void negativeIntervalIsLeftNegative() {
        Retry retry = Retry.of("billing", RetryConfig.custom()
            .maxAttempts(3)
            .intervalFunction(attempt -> -1L)
            .jitterMs(50L)
            .build());

        long interval = retry.asyncContext().onError(new IllegalStateException("down"));

        assertThat(interval).isEqualTo(-1L);
    }

    @Test
    void builderRejectsInvalidJitterMs() {
        assertThatThrownBy(() -> RetryConfig.custom().jitterMs((Long) null))
            .isInstanceOf(IllegalArgumentException.class)
            .hasMessageContaining("jitterMs");
        assertThatThrownBy(() -> RetryConfig.custom().jitterMs(0L))
            .isInstanceOf(IllegalArgumentException.class)
            .hasMessageContaining("jitterMs");
        assertThatThrownBy(() -> RetryConfig.custom().jitterMs(-1L))
            .isInstanceOf(IllegalArgumentException.class)
            .hasMessageContaining("jitterMs");
        assertThatThrownBy(() -> RetryConfig.custom().jitterMs(Integer.MAX_VALUE))
            .isInstanceOf(IllegalArgumentException.class)
            .hasMessageContaining("jitterMs");
        assertThatThrownBy(() -> RetryConfig.custom().jitter(null))
            .isInstanceOf(IllegalArgumentException.class)
            .hasMessageContaining("jitter");
    }

    @Test
    void jitterMsSurvivesALaterStrategy() {
        RetryConfig config = RetryConfig.custom()
            .jitterMs(40L)
            .jitter(JitterConfig.of(JitterStrategy.FULL).minSpread(Duration.ofMillis(20)))
            .build();

        assertThat(config.getJitterConfig().getStrategy()).isEqualTo(JitterStrategy.FULL);
        assertThat(config.getJitterConfig().getJitterMs()).isEqualTo(40L);
    }

    @Test
    void copiedConfigKeepsJitter() {
        RetryConfig original = RetryConfig.custom().jitterMs(30L).build();

        RetryConfig copy = RetryConfig.from(original).build();

        assertThat(copy.getJitterConfig()).isEqualTo(original.getJitterConfig());
    }
}
