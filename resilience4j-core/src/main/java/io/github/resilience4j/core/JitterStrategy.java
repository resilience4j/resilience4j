package io.github.resilience4j.core;

/**
 * How a retry wait is spread around the base interval.
 * <p>
 * {@link #NONE} leaves the base interval unchanged. The other strategies draw a wait from that
 * base so callers that fail together do not retry on the same millisecond.
 */
public enum JitterStrategy {
    /**
     * Use the base interval as calculated. This is the default.
     */
    NONE,
    /**
     * Symmetric band around the base interval, matching {@code IntervalFunction.ofRandomized}.
     * The width of the band is {@code randomizationFactor * base}.
     */
    RANDOMIZED,
    /**
     * Uniform draw from {@code 1} through the base interval (AWS full jitter).
     */
    FULL,
    /**
     * Draw between the base interval and three times the previous wait (AWS decorrelated jitter).
     * The previous wait is remembered per call, not on the shared retry instance.
     */
    DECORRELATED;

    /**
     * Parses a configuration value. Blank and unknown names are rejected. Matching ignores case.
     *
     * @param raw the raw configuration text
     * @return the strategy
     */
    public static JitterStrategy fromConfiguration(String raw) {
        if (raw == null) {
            throw new IllegalArgumentException("jitterStrategy must not be null");
        }
        String text = raw.trim();
        if (text.isEmpty()) {
            throw new IllegalArgumentException("jitterStrategy must not be blank");
        }
        try {
            return valueOf(text.toUpperCase(java.util.Locale.ROOT));
        } catch (IllegalArgumentException ex) {
            throw new IllegalArgumentException(
                "jitterStrategy must be one of none, randomized, full, decorrelated but was " + raw);
        }
    }
}
