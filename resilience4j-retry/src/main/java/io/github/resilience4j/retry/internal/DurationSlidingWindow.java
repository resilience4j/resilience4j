/*
 *
 *  Copyright 2026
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
package io.github.resilience4j.retry.internal;

import java.util.Arrays;

/**
 * Keeps the most recent call durations in a fixed-size ring buffer and computes percentiles over
 * them. Recording is O(1); computing a percentile copies and sorts the buffer, which is meant to
 * happen only when metrics are read (e.g. on a scrape), not on the call path.
 */
final class DurationSlidingWindow {

    static final int DEFAULT_SIZE = 1024;

    private final long[] samples;
    private int nextIndex;
    private int size;

    DurationSlidingWindow(int capacity) {
        if (capacity < 1) {
            throw new IllegalArgumentException("capacity must be at least 1, was " + capacity);
        }
        this.samples = new long[capacity];
    }

    synchronized void record(long durationNanos) {
        samples[nextIndex] = durationNanos;
        nextIndex = (nextIndex + 1) % samples.length;
        if (size < samples.length) {
            size++;
        }
    }

    /**
     * Returns the value at the given percentile using the nearest-rank method, or 0 when no
     * durations have been recorded yet.
     *
     * @param percentile a value in the range (0, 1], e.g. 0.5 for the median or 0.95 for p95
     * @return the duration in nanoseconds at that percentile
     */
    long percentile(double percentile) {
        if (!(percentile > 0.0 && percentile <= 1.0)) {
            throw new IllegalArgumentException(
                "percentile must be greater than 0 and at most 1, was " + percentile);
        }
        final long[] snapshot;
        synchronized (this) {
            snapshot = Arrays.copyOf(samples, size);
        }
        if (snapshot.length == 0) {
            return 0L;
        }
        Arrays.sort(snapshot);
        int rank = (int) Math.ceil(percentile * snapshot.length);
        return snapshot[Math.max(rank, 1) - 1];
    }
}
