package io.github.resilience4j.common.retry.configuration;

import io.github.resilience4j.common.CompositeCustomizer;
import io.github.resilience4j.core.JitterStrategy;
import io.github.resilience4j.core.JitterValidations;
import io.github.resilience4j.retry.RetryConfig;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class RetryJitterConfigurationTest {

    @Test
    void missingJitterLeavesTheFixedWait() {
        RetryConfig config = config(properties -> properties.setWaitDuration(Duration.ofMillis(100)));

        assertThat(config.getJitterConfig().isActive()).isFalse();
        assertThat(config.getIntervalBiFunction().apply(1, null)).isEqualTo(100L);
    }

    @Test
    void enableRandomizedWaitSelectsTheSymmetricStrategyWithoutChangingTheBase() {
        RetryConfig config = config(properties -> {
            properties.setWaitDuration(Duration.ofMillis(100));
            properties.setEnableRandomizedWait(true);
            properties.setRandomizedWaitFactor(0.5d);
        });

        assertThat(config.getJitterConfig().getStrategy()).isEqualTo(JitterStrategy.RANDOMIZED);
        assertThat(config.getJitterConfig().getRandomizationFactor()).isEqualTo(0.5d);
        assertThat(config.getIntervalBiFunction().apply(1, null)).isEqualTo(100L);
        assertThat(config.getIntervalBiFunction().apply(2, null)).isEqualTo(100L);
    }

    @Test
    void jitterStrategyWinsOverEnableRandomizedWait() {
        RetryConfig config = config(properties -> {
            properties.setWaitDuration(Duration.ofMillis(100));
            properties.setEnableRandomizedWait(true);
            properties.setJitterStrategy(JitterStrategy.FULL);
            properties.setJitterMs(50L);
        });

        assertThat(config.getJitterConfig().getStrategy()).isEqualTo(JitterStrategy.FULL);
        assertThat(config.getJitterConfig().getJitterMs()).isEqualTo(50L);
        assertThat(config.getIntervalBiFunction().apply(1, null)).isEqualTo(100L);
    }

    @Test
    void exponentialBackoffStaysOnTheIntervalFunction() {
        RetryConfig config = config(properties -> {
            properties.setWaitDuration(Duration.ofMillis(100));
            properties.setEnableExponentialBackoff(true);
            properties.setExponentialBackoffMultiplier(2d);
            properties.setExponentialMaxWaitDuration(Duration.ofMillis(222));
            properties.setJitterStrategy(JitterStrategy.DECORRELATED);
        });

        assertThat(config.getIntervalBiFunction().apply(1, null)).isEqualTo(100L);
        assertThat(config.getIntervalBiFunction().apply(2, null)).isEqualTo(200L);
        assertThat(config.getIntervalBiFunction().apply(3, null)).isEqualTo(222L);
        assertThat(config.getJitterConfig().getStrategy()).isEqualTo(JitterStrategy.DECORRELATED);
    }

    @Test
    void propertySetterRejectsInvalidJitterMs() {
        CommonRetryConfigurationProperties.InstanceProperties properties =
            new CommonRetryConfigurationProperties.InstanceProperties();

        assertThatThrownBy(() -> properties.setJitterMs(null))
            .isInstanceOf(IllegalArgumentException.class)
            .hasMessageContaining("jitterMs");
        assertThatThrownBy(() -> properties.setJitterMs(0L))
            .isInstanceOf(IllegalArgumentException.class)
            .hasMessageContaining("jitterMs");
        assertThatThrownBy(() -> properties.setJitterMs(-1L))
            .isInstanceOf(IllegalArgumentException.class)
            .hasMessageContaining("jitterMs");
        assertThatThrownBy(() -> properties.setJitterMs(
            (long) Integer.MAX_VALUE - JitterValidations.DEFAULT_MIN_SPREAD_MILLIS + 1))
            .isInstanceOf(IllegalArgumentException.class)
            .hasMessageContaining("jitterMs");
        assertThatThrownBy(() -> properties.setJitterStrategy((JitterStrategy) null))
            .isInstanceOf(IllegalArgumentException.class)
            .hasMessageContaining("jitterStrategy");
        assertThatThrownBy(() -> properties.setJitterMinSpread(null))
            .isInstanceOf(IllegalArgumentException.class)
            .hasMessageContaining("jitterMinSpread");
        assertThatThrownBy(() -> properties.setJitterMinSpread(Duration.ZERO))
            .isInstanceOf(IllegalArgumentException.class)
            .hasMessageContaining("jitterMinSpread");
    }

    private static RetryConfig config(java.util.function.Consumer<CommonRetryConfigurationProperties.InstanceProperties> customizer) {
        CommonRetryConfigurationProperties properties = new CommonRetryConfigurationProperties();
        CommonRetryConfigurationProperties.InstanceProperties instance =
            new CommonRetryConfigurationProperties.InstanceProperties();
        customizer.accept(instance);
        properties.getInstances().put("backend", instance);
        return properties.createRetryConfig("backend", new CompositeCustomizer<>(List.of()));
    }
}
