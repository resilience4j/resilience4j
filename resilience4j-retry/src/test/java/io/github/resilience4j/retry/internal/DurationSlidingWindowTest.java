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

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class DurationSlidingWindowTest {

    @Test
    void shouldReturnZeroWhenEmpty() {
        DurationSlidingWindow window = new DurationSlidingWindow(10);

        assertThat(window.percentile(0.5)).isZero();
        assertThat(window.percentile(0.95)).isZero();
    }

    @Test
    void shouldComputeNearestRankPercentiles() {
        DurationSlidingWindow window = new DurationSlidingWindow(100);
        // record 1..100 in reverse order to make sure the window sorts before ranking
        for (long value = 100; value >= 1; value--) {
            window.record(value);
        }

        assertThat(window.percentile(0.5)).isEqualTo(50L);
        assertThat(window.percentile(0.95)).isEqualTo(95L);
        assertThat(window.percentile(0.99)).isEqualTo(99L);
        assertThat(window.percentile(1.0)).isEqualTo(100L);
        assertThat(window.percentile(0.001)).isEqualTo(1L);
    }

    @Test
    void shouldReturnTheOnlySampleForAnyPercentile() {
        DurationSlidingWindow window = new DurationSlidingWindow(10);
        window.record(42);

        assertThat(window.percentile(0.01)).isEqualTo(42L);
        assertThat(window.percentile(0.5)).isEqualTo(42L);
        assertThat(window.percentile(1.0)).isEqualTo(42L);
    }

    @Test
    void shouldOnlyKeepTheMostRecentSamplesWhenFull() {
        DurationSlidingWindow window = new DurationSlidingWindow(3);
        window.record(1000);
        window.record(1000);
        window.record(1000);
        // these overwrite the three old samples
        window.record(1);
        window.record(2);
        window.record(3);

        assertThat(window.percentile(1.0)).isEqualTo(3L);
        assertThat(window.percentile(0.5)).isEqualTo(2L);
    }

    @Test
    void shouldRejectPercentileOutOfRange() {
        DurationSlidingWindow window = new DurationSlidingWindow(10);

        for (double percentile : new double[]{0.0, -0.5, 1.01, Double.NaN}) {
            assertThatThrownBy(() -> window.percentile(percentile))
                .as("percentile %s", percentile)
                .isInstanceOf(IllegalArgumentException.class);
        }
    }

    @Test
    void shouldRejectNonPositiveCapacity() {
        assertThatThrownBy(() -> new DurationSlidingWindow(0))
            .isInstanceOf(IllegalArgumentException.class);
    }
}
