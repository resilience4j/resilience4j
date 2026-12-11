/*
 * Copyright 2026 Yevhenii Voievodin
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *        http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
package io.github.resilience4j.micrometer.tagged;

import io.github.resilience4j.retry.Retry;
import io.github.resilience4j.retry.RetryConfig;
import io.github.resilience4j.retry.RetryRegistry;
import io.micrometer.core.instrument.FunctionCounter;
import io.micrometer.core.instrument.FunctionTimer;
import io.micrometer.core.instrument.Meter;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.*;
import java.util.concurrent.TimeUnit;
import java.util.stream.Collectors;

import static io.github.resilience4j.micrometer.tagged.MetricsTestHelper.findMeterByKindAndNameTags;
import static io.github.resilience4j.micrometer.tagged.RetryMetricNames.DEFAULT_RETRY_CALLS;
import static io.github.resilience4j.micrometer.tagged.RetryMetricNames.DEFAULT_RETRY_CALL_DURATION;
import static io.github.resilience4j.micrometer.tagged.RetryMetricNames.DEFAULT_RETRY_CALL_DURATION_PERCENTILE;
import static io.github.resilience4j.micrometer.tagged.RetryMetricNames.DEFAULT_RETRY_RETRIES_DURATION;
import static io.github.resilience4j.micrometer.tagged.RetryMetricNames.DEFAULT_RETRY_WAIT_DURATION;
import static org.assertj.core.api.Assertions.assertThat;

class TaggedRetryMetricsTest {

    private MeterRegistry meterRegistry;
    private Retry retry;
    private RetryRegistry retryRegistry;
    private TaggedRetryMetrics taggedRetryMetrics;

    @BeforeEach
    void setUp() {
        meterRegistry = new SimpleMeterRegistry();
        retryRegistry = RetryRegistry.ofDefaults();

        retry = retryRegistry.retry("backendA");
        // record some basic stats
        retry.executeRunnable(() -> {
        });

        taggedRetryMetrics = TaggedRetryMetrics.ofRetryRegistry(retryRegistry);
        taggedRetryMetrics.bindTo(meterRegistry);
    }

    @Test
    void shouldAddMetricsForANewlyCreatedRetry() {
        Retry newRetry = retryRegistry.retry("backendB");

        assertThat(taggedRetryMetrics.meterIdMap).containsKeys("backendA", "backendB");
        assertThat(taggedRetryMetrics.meterIdMap.get("backendA")).hasSize(9);
        assertThat(taggedRetryMetrics.meterIdMap.get("backendB")).hasSize(9);

        List<Meter> meters = meterRegistry.getMeters();
        assertThat(meters).hasSize(18);

        Collection<FunctionCounter> counters = meterRegistry.get(DEFAULT_RETRY_CALLS)
            .functionCounters();

        Optional<FunctionCounter> successfulWithoutRetry = findMeterByKindAndNameTags(counters,
            "successful_without_retry", newRetry.getName());
        assertThat(successfulWithoutRetry).isPresent();
        assertThat(successfulWithoutRetry.get().count())
            .isEqualTo(newRetry.getMetrics().getNumberOfSuccessfulCallsWithoutRetryAttempt());
    }

    @Test
    void shouldAddCustomTags() {
        retryRegistry.retry("backendF", Map.of("key1", "value1"));
        assertThat(taggedRetryMetrics.meterIdMap).containsKeys("backendA", "backendF");
        assertThat(taggedRetryMetrics.meterIdMap.get("backendA")).hasSize(9);
        assertThat(taggedRetryMetrics.meterIdMap.get("backendF")).hasSize(9);
        List<Meter> meters = meterRegistry.getMeters();
        assertThat(meters).hasSize(18);
        assertThat(meterRegistry.get(DEFAULT_RETRY_CALLS).tag("key1", "value1")).isNotNull();

    }

    @Test
    void shouldRemovedMetricsForRemovedRetry() {
        List<Meter> meters = meterRegistry.getMeters();
        assertThat(meters).hasSize(9);

        assertThat(taggedRetryMetrics.meterIdMap).containsKeys("backendA");
        retryRegistry.remove("backendA");

        assertThat(taggedRetryMetrics.meterIdMap).isEmpty();

        meters = meterRegistry.getMeters();
        assertThat(meters).isEmpty();
    }

    @Test
    void shouldReplaceMetrics() {
        Collection<FunctionCounter> counters = meterRegistry.get(DEFAULT_RETRY_CALLS)
            .functionCounters();
        Optional<FunctionCounter> successfulWithoutRetry = findMeterByKindAndNameTags(counters,
            "successful_without_retry", retry.getName());
        assertThat(successfulWithoutRetry).isPresent();
        assertThat(successfulWithoutRetry.get().count())
            .isEqualTo(retry.getMetrics().getNumberOfSuccessfulCallsWithoutRetryAttempt());

        Retry newRetry = Retry.of(retry.getName(), RetryConfig.custom().maxAttempts(1).build());

        retryRegistry.replace(retry.getName(), newRetry);

        counters = meterRegistry.get(DEFAULT_RETRY_CALLS).functionCounters();
        successfulWithoutRetry = findMeterByKindAndNameTags(counters, "successful_without_retry",
            newRetry.getName());
        assertThat(successfulWithoutRetry).isPresent();
        assertThat(successfulWithoutRetry.get().count())
            .isEqualTo(newRetry.getMetrics().getNumberOfSuccessfulCallsWithoutRetryAttempt());
    }

    @Test
    void successfulWithoutRetryCallsGaugeReportsCorrespondingValue() {
        Collection<FunctionCounter> counters = meterRegistry.get(DEFAULT_RETRY_CALLS)
            .functionCounters();

        Optional<FunctionCounter> successfulWithoutRetry = findMeterByKindAndNameTags(counters,
            "successful_without_retry", retry.getName());
        assertThat(successfulWithoutRetry).isPresent();
        assertThat(successfulWithoutRetry.get().count())
            .isEqualTo(retry.getMetrics().getNumberOfSuccessfulCallsWithoutRetryAttempt());
    }

    @Test
    void successfulWithRetryCallsGaugeReportsCorrespondingValue() {
        Collection<FunctionCounter> counters = meterRegistry.get(DEFAULT_RETRY_CALLS)
            .functionCounters();

        Optional<FunctionCounter> successfulWithRetry = findMeterByKindAndNameTags(counters,
            "successful_with_retry", retry.getName());
        assertThat(successfulWithRetry).isPresent();
        assertThat(successfulWithRetry.get().count())
            .isEqualTo(retry.getMetrics().getNumberOfSuccessfulCallsWithRetryAttempt());
    }

    @Test
    void failedWithoutRetryCallsGaugeReportsCorrespondingValue() {
        Collection<FunctionCounter> counters = meterRegistry.get(DEFAULT_RETRY_CALLS)
            .functionCounters();

        Optional<FunctionCounter> failedWithoutRetry = findMeterByKindAndNameTags(counters,
            "failed_without_retry", retry.getName());
        assertThat(failedWithoutRetry).isPresent();
        assertThat(failedWithoutRetry.get().count())
            .isEqualTo(retry.getMetrics().getNumberOfFailedCallsWithoutRetryAttempt());
    }

    @Test
    void failedWithRetryCallsGaugeReportsCorrespondingValue() {
        Collection<FunctionCounter> counters = meterRegistry.get(DEFAULT_RETRY_CALLS)
            .functionCounters();

        Optional<FunctionCounter> failedWithRetry = findMeterByKindAndNameTags(counters,
            "failed_with_retry", retry.getName());
        assertThat(failedWithRetry).isPresent();
        assertThat(failedWithRetry.get().count())
            .isEqualTo(retry.getMetrics().getNumberOfFailedCallsWithRetryAttempt());
    }

    @Test
    void metricsAreRegisteredWithCustomNames() {
        MeterRegistry meterRegistry = new SimpleMeterRegistry();
        RetryRegistry retryRegistry = RetryRegistry.ofDefaults();
        retryRegistry.retry("backendA");
        TaggedRetryMetrics.ofRetryRegistry(
            RetryMetricNames.custom()
                .callsMetricName("custom_calls")
                .callDurationMetricName("custom_call_duration")
                .callDurationPercentileMetricName("custom_call_duration_percentile")
                .retriesDurationMetricName("custom_retries_duration")
                .waitDurationMetricName("custom_wait_duration")
                .build(),
            retryRegistry
        ).bindTo(meterRegistry);

        Set<String> metricNames = meterRegistry.getMeters()
            .stream()
            .map(Meter::getId)
            .map(Meter.Id::getName)
            .collect(Collectors.toSet());

        assertThat(metricNames).hasSameElementsAs(List.of("custom_calls", "custom_call_duration",
            "custom_call_duration_percentile", "custom_retries_duration", "custom_wait_duration"));
    }

    @Test
    void shouldExportDurationMetricsOfARetriedCall() {
        Retry timedRetry = retryRegistry.retry("timed", RetryConfig.custom()
            .maxAttempts(3)
            .waitDuration(Duration.ofMillis(5))
            .build());
        int[] attempts = {0};
        timedRetry.executeSupplier(() -> {
            if (attempts[0]++ == 0) {
                throw new IllegalStateException("first attempt fails");
            }
            return "ok";
        });
        Retry.Metrics metrics = timedRetry.getMetrics();

        FunctionTimer callDuration = meterRegistry.get(DEFAULT_RETRY_CALL_DURATION)
            .tag(TagNames.NAME, "timed").functionTimer();
        assertThat(callDuration.count()).isEqualTo(1.0);
        assertThat(callDuration.totalTime(TimeUnit.NANOSECONDS))
            .isEqualTo((double) metrics.getTotalCallDuration().toNanos());
        assertThat(callDuration.mean(TimeUnit.NANOSECONDS))
            .isEqualTo((double) metrics.getAverageCallDuration().toNanos());

        FunctionTimer retriesDuration = meterRegistry.get(DEFAULT_RETRY_RETRIES_DURATION)
            .tag(TagNames.NAME, "timed").functionTimer();
        assertThat(retriesDuration.count()).isEqualTo(1.0);
        assertThat(retriesDuration.totalTime(TimeUnit.NANOSECONDS))
            .isEqualTo((double) metrics.getTotalRetryDuration().toNanos());

        FunctionTimer waitDuration = meterRegistry.get(DEFAULT_RETRY_WAIT_DURATION)
            .tag(TagNames.NAME, "timed").functionTimer();
        assertThat(waitDuration.count()).isEqualTo(1.0);
        assertThat(waitDuration.totalTime(TimeUnit.MILLISECONDS)).isEqualTo(5.0);

        for (String quantile : List.of("0.5", "0.95")) {
            double exported = meterRegistry.get(DEFAULT_RETRY_CALL_DURATION_PERCENTILE)
                .tag(TagNames.NAME, "timed").tag("quantile", quantile)
                .timeGauge().value(TimeUnit.NANOSECONDS);
            assertThat(exported)
                .isEqualTo((double) metrics.getCallDurationPercentile(Double.parseDouble(quantile)).toNanos());
        }
        // the call contains a 5ms wait, so it cannot be shorter than that
        assertThat(callDuration.totalTime(TimeUnit.MILLISECONDS)).isGreaterThanOrEqualTo(5.0);
    }
}
