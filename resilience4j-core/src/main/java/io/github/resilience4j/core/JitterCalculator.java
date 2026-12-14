package io.github.resilience4j.core;

/**
 * Turns a base retry interval into the wait that is actually used.
 * <p>
 * The base interval is the fixed or exponential wait. A {@link JitterStrategy} may replace it.
 * A client {@code jitterMs} is then added as a salted draw, never as the raw budget. Callers that
 * share a config therefore do not land on the same extra delay.
 */
public final class JitterCalculator {

    private JitterCalculator() {
    }

    /**
     * @param baseMillis interval from the retry interval function, in milliseconds. A negative
     *                   value means "do not retry" and is returned unchanged.
     * @param config jitter settings
     * @param retryName retry instance name, mixed into the salt so different downstreams diverge
     * @param contextSeed per-call seed mixed into the client-budget salt
     * @param previousSleep previous wait for this call, used by {@link JitterStrategy#DECORRELATED}
     * @param hasPreviousSleep {@code false} on the first wait of a call
     * @param random per-call random source
     * @return the wait in milliseconds
     */
    public static long apply(long baseMillis, JitterConfig config, String retryName, long contextSeed,
                             long previousSleep, boolean hasPreviousSleep, JitterRandom random) {
        if (baseMillis < 0 || config == null || !config.isActive()) {
            return baseMillis;
        }
        long strategyWait = applyStrategy(baseMillis, config, retryName, previousSleep, hasPreviousSleep, random);
        Long budget = config.getJitterMs();
        if (budget == null) {
            return strategyWait;
        }
        long extra = clientExtra(budget, config.getMinSpreadMillis(), retryName, contextSeed, random);
        return addClamped(strategyWait, extra, phase(retryName, contextSeed, config.getMinSpreadMillis()));
    }

    private static long applyStrategy(long baseMillis, JitterConfig config, String retryName,
                                      long previousSleep, boolean hasPreviousSleep, JitterRandom random) {
        switch (config.getStrategy()) {
            case RANDOMIZED:
                return randomized(baseMillis, config, retryName, random);
            case FULL:
                return full(baseMillis, config, retryName, random);
            case DECORRELATED:
                return decorrelated(baseMillis, config, retryName, previousSleep, hasPreviousSleep, random);
            case NONE:
            default:
                return baseMillis;
        }
    }

    private static long randomized(long baseMillis, JitterConfig config, String retryName, JitterRandom random) {
        double base = Math.max(0d, baseMillis);
        double delta = config.getRandomizationFactor() * base;
        double min = base - delta;
        double max = base + delta;
        long minSpread = config.getMinSpreadMillis();
        if (max - min < minSpread) {
            double half = minSpread / 2.0d;
            min = base - half;
            max = min + minSpread;
        }
        if (min < 0d) {
            max -= min;
            min = 0d;
        }
        double raw = min + (random.nextDouble() * (max - min + 1d));
        if (raw < 1.0d) {
            return floored(retryName, minSpread);
        }
        return (long) raw;
    }

    private static long full(long baseMillis, JitterConfig config, String retryName, JitterRandom random) {
        long minSpread = config.getMinSpreadMillis();
        long cap = Math.max(1L, baseMillis);
        if (cap < minSpread) {
            cap = minSpread;
        }
        long drawn = 1L + random.nextLong(cap);
        if (drawn <= 1L) {
            long floored = floored(retryName, minSpread);
            return Math.min(floored, cap);
        }
        return drawn;
    }

    private static long decorrelated(long baseMillis, JitterConfig config, String retryName,
                                     long previousSleep, boolean hasPreviousSleep, JitterRandom random) {
        long minSpread = config.getMinSpreadMillis();
        long low = Math.max(1L, baseMillis);
        long previous = hasPreviousSleep ? Math.max(1L, previousSleep) : low;
        long high = saturatingMultiply(previous, 3L);
        if (high <= low) {
            high = low + minSpread;
        }
        long span = high - low;
        if (span < minSpread) {
            high = low + minSpread;
            span = minSpread;
        }
        long drawn = low + random.nextLong(span);
        if (drawn < 1L) {
            return floored(retryName, minSpread);
        }
        return drawn;
    }

    private static long clientExtra(long jitterMs, long minSpreadMillis, String retryName, long contextSeed,
                                    JitterRandom random) {
        long saltSpan = JitterValidations.saltSpan(jitterMs, minSpreadMillis);
        long draw = random.nextLong(jitterMs);
        long phase = 1L + Math.floorMod(nameHash(retryName) ^ contextSeed, saltSpan);
        return Math.min(jitterMs + saltSpan, draw + phase);
    }

    private static long addClamped(long base, long extra, long phase) {
        if (extra <= 0) {
            return base;
        }
        if (base > Long.MAX_VALUE - extra) {
            long salt = Math.max(1L, phase);
            return Long.MAX_VALUE - salt;
        }
        return base + extra;
    }

    private static long floored(String retryName, long minSpread) {
        long span = Math.max(1L, minSpread);
        return 1L + Math.floorMod(nameHash(retryName), span);
    }

    private static long phase(String retryName, long contextSeed, long minSpread) {
        long span = Math.max(1L, minSpread);
        return 1L + Math.floorMod(nameHash(retryName) ^ contextSeed, span);
    }

    private static long nameHash(String retryName) {
        return retryName == null ? 0L : retryName.hashCode();
    }

    private static long saturatingMultiply(long value, long factor) {
        if (value <= 0) {
            return 0L;
        }
        if (value > Long.MAX_VALUE / factor) {
            return Long.MAX_VALUE;
        }
        return value * factor;
    }
}
