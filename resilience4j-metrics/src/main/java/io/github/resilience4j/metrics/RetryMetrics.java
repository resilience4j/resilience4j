package io.github.resilience4j.metrics;

import com.codahale.metrics.Gauge;
import com.codahale.metrics.Metric;
import com.codahale.metrics.MetricRegistry;
import com.codahale.metrics.MetricSet;
import io.github.resilience4j.retry.Retry;
import io.github.resilience4j.retry.RetryRegistry;

import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static com.codahale.metrics.MetricRegistry.name;
import static io.github.resilience4j.retry.utils.MetricNames.*;
import static java.util.Objects.requireNonNull;

/**
 * An adapter which exports {@link Retry.Metrics} as Dropwizard Metrics Gauges.
 */
public class RetryMetrics implements MetricSet {

    private final MetricRegistry metricRegistry;

    private RetryMetrics(Iterable<Retry> retries) {
        this(DEFAULT_PREFIX, retries, new MetricRegistry());
    }

    private RetryMetrics(String prefix, Iterable<Retry> retries, MetricRegistry metricRegistry) {
        requireNonNull(prefix);
        requireNonNull(retries);
        requireNonNull(metricRegistry);
        this.metricRegistry = metricRegistry;
        retries.forEach(retry -> {
            String name = retry.getName();
            metricRegistry.register(name(prefix, name, SUCCESSFUL_CALLS_WITHOUT_RETRY),
                (Gauge<Long>) () -> retry.getMetrics()
                    .getNumberOfSuccessfulCallsWithoutRetryAttempt());
            metricRegistry.register(name(prefix, name, SUCCESSFUL_CALLS_WITH_RETRY),
                (Gauge<Long>) () -> retry.getMetrics()
                    .getNumberOfSuccessfulCallsWithRetryAttempt());
            metricRegistry.register(name(prefix, name, FAILED_CALLS_WITHOUT_RETRY),
                (Gauge<Long>) () -> retry.getMetrics().getNumberOfFailedCallsWithoutRetryAttempt());
            metricRegistry.register(name(prefix, name, FAILED_CALLS_WITH_RETRY),
                (Gauge<Long>) () -> retry.getMetrics().getNumberOfFailedCallsWithRetryAttempt());
            durationGauges(retry).forEach(
                (metricName, gauge) -> metricRegistry.register(name(prefix, name, metricName), gauge));
        });
    }

    public static RetryMetrics ofRetryRegistry(String prefix, RetryRegistry retryRegistry,
        MetricRegistry metricRegistry) {
        return new RetryMetrics(prefix, retryRegistry.getAllRetries(), metricRegistry);
    }

    public static RetryMetrics ofRetryRegistry(String prefix, RetryRegistry retryRegistry) {
        return new RetryMetrics(prefix, retryRegistry.getAllRetries(), new MetricRegistry());
    }

    public static RetryMetrics ofRetryRegistry(RetryRegistry retryRegistry,
        MetricRegistry metricRegistry) {
        return new RetryMetrics(DEFAULT_PREFIX, retryRegistry.getAllRetries(), metricRegistry);
    }

    public static RetryMetrics ofRetryRegistry(RetryRegistry retryRegistry) {
        return new RetryMetrics(retryRegistry.getAllRetries());
    }

    public static RetryMetrics ofIterable(String prefix, Iterable<Retry> retries) {
        return new RetryMetrics(prefix, retries, new MetricRegistry());
    }

    public static RetryMetrics ofIterable(Iterable<Retry> retries) {
        return new RetryMetrics(retries);
    }

    public static RetryMetrics ofRetry(Retry retry) {
        return new RetryMetrics(List.of(retry));
    }

    /**
     * Creates the duration gauges of a Retry, keyed by metric name. All values are in
     * milliseconds, with fractions, so that calls shorter than a millisecond are not shown as 0.
     *
     * @param retry the Retry to read the durations from
     * @return the gauges, in a stable order
     */
    public static Map<String, Gauge<Double>> durationGauges(Retry retry) {
        Map<String, Gauge<Double>> gauges = new LinkedHashMap<>();
        gauges.put(CALL_DURATION_TOTAL_MS,
            () -> toMillis(retry.getMetrics().getTotalCallDuration()));
        gauges.put(CALL_DURATION_AVERAGE_MS,
            () -> toMillis(retry.getMetrics().getAverageCallDuration()));
        gauges.put(CALL_DURATION_P50_MS,
            () -> toMillis(retry.getMetrics().getCallDurationPercentile(0.5)));
        gauges.put(CALL_DURATION_P95_MS,
            () -> toMillis(retry.getMetrics().getCallDurationPercentile(0.95)));
        gauges.put(RETRIES_DURATION_TOTAL_MS,
            () -> toMillis(retry.getMetrics().getTotalRetryDuration()));
        gauges.put(RETRIES_DURATION_AVERAGE_MS,
            () -> toMillis(retry.getMetrics().getAverageRetryDuration()));
        gauges.put(WAIT_DURATION_TOTAL_MS,
            () -> toMillis(retry.getMetrics().getTotalWaitDuration()));
        gauges.put(WAIT_DURATION_AVERAGE_MS,
            () -> toMillis(retry.getMetrics().getAverageWaitDuration()));
        return gauges;
    }

    private static double toMillis(Duration duration) {
        return duration.toNanos() / 1_000_000.0;
    }

    @Override
    public Map<String, Metric> getMetrics() {
        return metricRegistry.getMetrics();
    }
}
