package io.github.resilience4j.core;

/**
 * Random source used by retry jitter. A bound is exclusive and must be positive.
 * <p>
 * Production calls use a per-attempt {@code SplittableRandom}. Tests pass a fixed sequence.
 */
public interface JitterRandom {

    /**
     * @param bound exclusive upper bound, must be {@code > 0}
     * @return a value in {@code [0, bound)}
     */
    long nextLong(long bound);

    /**
     * @return a value in {@code [0, 1)}
     */
    double nextDouble();
}
