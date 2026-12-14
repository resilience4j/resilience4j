package io.github.resilience4j.core;

import io.github.resilience4j.core.lang.Nullable;

import java.io.Serializable;
import java.time.Duration;
import java.util.Objects;

/**
 * Retry jitter settings. The base interval (fixed or exponential) is calculated first. This
 * configuration then decides how that interval is spread, and an optional client {@code jitterMs}
 * budget that is never added as a raw constant.
 */
public final class JitterConfig implements Serializable {

    private static final long serialVersionUID = 1L;

    public static final double DEFAULT_RANDOMIZATION_FACTOR = 0.5d;

    private final JitterStrategy strategy;
    private final double randomizationFactor;
    private final long minSpreadMillis;
    @Nullable
    private final Long jitterMs;

    private JitterConfig(JitterStrategy strategy, double randomizationFactor, long minSpreadMillis,
                         @Nullable Long jitterMs) {
        this.strategy = Objects.requireNonNull(strategy, "jitter strategy must not be null");
        this.randomizationFactor = randomizationFactor;
        this.minSpreadMillis = minSpreadMillis;
        this.jitterMs = jitterMs;
    }

    /**
     * No jitter. The base interval is used as calculated.
     */
    public static JitterConfig none() {
        return of(JitterStrategy.NONE);
    }

    /**
     * A jitter configuration for {@code strategy} with the default factor ({@code 0.5}) and
     * minimum spread ({@code 20ms}).
     */
    public static JitterConfig of(JitterStrategy strategy) {
        if (strategy == null) {
            throw new IllegalArgumentException("jitter strategy must not be null");
        }
        return new JitterConfig(strategy, DEFAULT_RANDOMIZATION_FACTOR,
            JitterValidations.DEFAULT_MIN_SPREAD_MILLIS, null);
    }

    public JitterConfig minSpread(Duration minSpread) {
        long millis = JitterValidations.requireMinSpreadMillis(minSpread);
        Long budget = revalidateBudget(millis);
        return new JitterConfig(strategy, randomizationFactor, millis, budget);
    }

    public JitterConfig randomizationFactor(double randomizationFactor) {
        return new JitterConfig(strategy,
            JitterValidations.requireRandomizationFactor(randomizationFactor),
            minSpreadMillis, jitterMs);
    }

    /**
     * Sets the client jitter budget. {@code null} is rejected. The value is a budget, not the
     * number of milliseconds that will be added.
     */
    public JitterConfig withJitterMs(@Nullable Long jitterMs) {
        long validated = JitterValidations.requireJitterMs(jitterMs, minSpreadMillis);
        return new JitterConfig(strategy, randomizationFactor, minSpreadMillis, validated);
    }

    public JitterStrategy getStrategy() {
        return strategy;
    }

    public double getRandomizationFactor() {
        return randomizationFactor;
    }

    public long getMinSpreadMillis() {
        return minSpreadMillis;
    }

    /**
     * @return the client jitter budget, or {@code null} when the caller did not set one
     */
    @Nullable
    public Long getJitterMs() {
        return jitterMs;
    }

    /**
     * @return {@code true} when a strategy other than {@link JitterStrategy#NONE} is selected or a
     * client {@code jitterMs} is set
     */
    public boolean isActive() {
        return strategy != JitterStrategy.NONE || jitterMs != null;
    }

    private @Nullable Long revalidateBudget(long minSpreadMillis) {
        if (jitterMs == null) {
            return null;
        }
        return JitterValidations.requireJitterMs(jitterMs, minSpreadMillis);
    }

    @Override
    public boolean equals(Object other) {
        if (this == other) {
            return true;
        }
        if (!(other instanceof JitterConfig)) {
            return false;
        }
        JitterConfig that = (JitterConfig) other;
        return Double.compare(that.randomizationFactor, randomizationFactor) == 0
            && minSpreadMillis == that.minSpreadMillis
            && strategy == that.strategy
            && Objects.equals(jitterMs, that.jitterMs);
    }

    @Override
    public int hashCode() {
        return Objects.hash(strategy, randomizationFactor, minSpreadMillis, jitterMs);
    }

    @Override
    public String toString() {
        return "JitterConfig{" +
            "strategy=" + strategy +
            ", randomizationFactor=" + randomizationFactor +
            ", minSpreadMillis=" + minSpreadMillis +
            ", jitterMs=" + jitterMs +
            '}';
    }
}
