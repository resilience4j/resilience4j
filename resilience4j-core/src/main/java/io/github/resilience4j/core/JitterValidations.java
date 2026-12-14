package io.github.resilience4j.core;

import io.github.resilience4j.core.lang.Nullable;

import java.time.Duration;

/**
 * Shared checks for client-supplied jitter settings. The builder, Spring properties, and
 * commons-configuration all call this class so the rules cannot drift.
 */
public final class JitterValidations {

    public static final long DEFAULT_MIN_SPREAD_MILLIS = 20L;

    private JitterValidations() {
    }

    /**
     * @param jitterMs client jitter budget in whole milliseconds
     * @param minSpreadMillis spread used to size the salt added on top of {@code jitterMs}
     * @return the validated budget
     */
    public static long requireJitterMs(@Nullable Long jitterMs, long minSpreadMillis) {
        if (jitterMs == null) {
            throw new IllegalArgumentException("jitterMs must not be null");
        }
        long spread = requireMinSpreadMillis(minSpreadMillis);
        if (jitterMs <= 0) {
            throw new IllegalArgumentException("jitterMs must be greater than 0: " + jitterMs);
        }
        long saltSpan = saltSpan(jitterMs, spread);
        long max = Integer.MAX_VALUE - saltSpan;
        if (jitterMs > max) {
            throw new IllegalArgumentException(
                "jitterMs must be <= " + max + " but was " + jitterMs);
        }
        return jitterMs;
    }

    /**
     * Parses a configuration value that must be a whole number of milliseconds.
     * Blank, fractional, and non-numeric text is rejected. {@code null} is rejected.
     *
     * @param raw the raw configuration text
     * @param minSpreadMillis spread used to size the salt
     * @return the validated budget
     */
    public static long parseJitterMs(@Nullable String raw, long minSpreadMillis) {
        if (raw == null) {
            throw new IllegalArgumentException("jitterMs must not be null");
        }
        String text = raw.trim();
        if (text.isEmpty()) {
            throw new IllegalArgumentException("jitterMs must not be blank");
        }
        if (text.charAt(0) == '-') {
            throw new IllegalArgumentException("jitterMs must be greater than 0: " + text);
        }
        if (!isDigits(text)) {
            throw new IllegalArgumentException(
                "jitterMs must be a whole number of milliseconds but was " + text);
        }
        try {
            return requireJitterMs(Long.parseLong(text), minSpreadMillis);
        } catch (NumberFormatException ex) {
            throw new IllegalArgumentException(
                "jitterMs must be a whole number of milliseconds but was " + text);
        }
    }

    public static long requireMinSpreadMillis(long minSpreadMillis) {
        if (minSpreadMillis < 1) {
            throw new IllegalArgumentException(
                "jitterMinSpread must be at least 1ms but was " + minSpreadMillis);
        }
        if (minSpreadMillis > Integer.MAX_VALUE) {
            throw new IllegalArgumentException(
                "jitterMinSpread must be <= " + Integer.MAX_VALUE + "ms but was " + minSpreadMillis);
        }
        return minSpreadMillis;
    }

    public static long requireMinSpreadMillis(@Nullable Duration minSpread) {
        if (minSpread == null) {
            throw new IllegalArgumentException("jitterMinSpread must not be null");
        }
        if (minSpread.isNegative() || minSpread.isZero()) {
            throw new IllegalArgumentException(
                "jitterMinSpread must be at least 1ms but was " + minSpread);
        }
        long millis = minSpread.toMillis();
        if (minSpread.getNano() % 1_000_000 != 0 || millis < 1) {
            throw new IllegalArgumentException(
                "jitterMinSpread must be a whole number of milliseconds but was " + minSpread);
        }
        return requireMinSpreadMillis(millis);
    }

    public static double requireRandomizationFactor(double randomizationFactor) {
        if (randomizationFactor < 0.0d || randomizationFactor > 1.0d) {
            throw new IllegalArgumentException(
                "Illegal argument randomizationFactor: " + randomizationFactor);
        }
        return randomizationFactor;
    }

    /**
     * Salt added on top of a client {@code jitterMs}. At least 1ms, and at most the smaller of
     * the client budget and the configured minimum spread.
     */
    public static long saltSpan(long jitterMs, long minSpreadMillis) {
        long span = Math.min(jitterMs, minSpreadMillis);
        return Math.max(1L, span);
    }

    private static boolean isDigits(String text) {
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (c < '0' || c > '9') {
                return false;
            }
        }
        return true;
    }
}
