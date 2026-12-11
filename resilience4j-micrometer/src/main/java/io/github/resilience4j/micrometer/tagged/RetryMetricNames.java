package io.github.resilience4j.micrometer.tagged;

import static java.util.Objects.requireNonNull;

public class RetryMetricNames {

    public static final String DEFAULT_RETRY_CALLS = "resilience4j.retry.calls";
    public static final String DEFAULT_RETRY_CALL_DURATION = "resilience4j.retry.call.duration";
    public static final String DEFAULT_RETRY_CALL_DURATION_PERCENTILE =
        "resilience4j.retry.call.duration.percentile";
    public static final String DEFAULT_RETRY_RETRIES_DURATION = "resilience4j.retry.retries.duration";
    public static final String DEFAULT_RETRY_WAIT_DURATION = "resilience4j.retry.wait.duration";

    /**
     * Returns a builder for creating custom metric names. Note that names have default values,
     * so only desired metrics can be renamed.
     *
     * @return The builder.
     */
    public static Builder custom() {
        return new Builder();
    }

    /**
     * Returns default metric names.
     *
     * @return The default {@link RetryMetricNames} instance.
     */
    public static RetryMetricNames ofDefaults() {
        return new RetryMetricNames();
    }

    private String callsMetricName = DEFAULT_RETRY_CALLS;
    private String callDurationMetricName = DEFAULT_RETRY_CALL_DURATION;
    private String callDurationPercentileMetricName = DEFAULT_RETRY_CALL_DURATION_PERCENTILE;
    private String retriesDurationMetricName = DEFAULT_RETRY_RETRIES_DURATION;
    private String waitDurationMetricName = DEFAULT_RETRY_WAIT_DURATION;

    protected RetryMetricNames() {
    }

    /**
     * Returns the metric name for retry calls, defaults to {@value DEFAULT_RETRY_CALLS}.
     *
     * @return The metric name for retry calls.
     */
    public String getCallsMetricName() {
        return callsMetricName;
    }

    /**
     * Returns the metric name for the duration of whole calls, including all attempts and waits,
     * defaults to {@value DEFAULT_RETRY_CALL_DURATION}.
     *
     * @return The metric name for the call duration.
     */
    public String getCallDurationMetricName() {
        return callDurationMetricName;
    }

    /**
     * Returns the metric name for call duration percentiles, defaults to
     * {@value DEFAULT_RETRY_CALL_DURATION_PERCENTILE}.
     *
     * @return The metric name for call duration percentiles.
     */
    public String getCallDurationPercentileMetricName() {
        return callDurationPercentileMetricName;
    }

    /**
     * Returns the metric name for the time spent on retries, defaults to
     * {@value DEFAULT_RETRY_RETRIES_DURATION}.
     *
     * @return The metric name for the time spent on retries.
     */
    public String getRetriesDurationMetricName() {
        return retriesDurationMetricName;
    }

    /**
     * Returns the metric name for the time spent waiting between attempts, defaults to
     * {@value DEFAULT_RETRY_WAIT_DURATION}.
     *
     * @return The metric name for the wait duration.
     */
    public String getWaitDurationMetricName() {
        return waitDurationMetricName;
    }

    /**
     * Helps building custom instance of {@link RetryMetricNames}.
     */
    public static class Builder {

        private final RetryMetricNames retryMetricNames = new RetryMetricNames();

        /**
         * Overrides the default metric name {@value RetryMetricNames#DEFAULT_RETRY_CALLS} with a
         * given one.
         *
         * @param callsMetricName The metric name for retry calls.
         * @return The builder.
         */
        public Builder callsMetricName(String callsMetricName) {
            retryMetricNames.callsMetricName = requireNonNull(callsMetricName);
            return this;
        }

        /**
         * Overrides the default metric name
         * {@value RetryMetricNames#DEFAULT_RETRY_CALL_DURATION} with a given one.
         *
         * @param callDurationMetricName The metric name for the call duration.
         * @return The builder.
         */
        public Builder callDurationMetricName(String callDurationMetricName) {
            retryMetricNames.callDurationMetricName = requireNonNull(callDurationMetricName);
            return this;
        }

        /**
         * Overrides the default metric name
         * {@value RetryMetricNames#DEFAULT_RETRY_CALL_DURATION_PERCENTILE} with a given one.
         *
         * @param callDurationPercentileMetricName The metric name for call duration percentiles.
         * @return The builder.
         */
        public Builder callDurationPercentileMetricName(String callDurationPercentileMetricName) {
            retryMetricNames.callDurationPercentileMetricName =
                requireNonNull(callDurationPercentileMetricName);
            return this;
        }

        /**
         * Overrides the default metric name
         * {@value RetryMetricNames#DEFAULT_RETRY_RETRIES_DURATION} with a given one.
         *
         * @param retriesDurationMetricName The metric name for the time spent on retries.
         * @return The builder.
         */
        public Builder retriesDurationMetricName(String retriesDurationMetricName) {
            retryMetricNames.retriesDurationMetricName = requireNonNull(retriesDurationMetricName);
            return this;
        }

        /**
         * Overrides the default metric name
         * {@value RetryMetricNames#DEFAULT_RETRY_WAIT_DURATION} with a given one.
         *
         * @param waitDurationMetricName The metric name for the wait duration.
         * @return The builder.
         */
        public Builder waitDurationMetricName(String waitDurationMetricName) {
            retryMetricNames.waitDurationMetricName = requireNonNull(waitDurationMetricName);
            return this;
        }

        /**
         * Builds {@link RetryMetricNames} instance.
         *
         * @return The built {@link RetryMetricNames} instance.
         */
        public RetryMetricNames build() {
            return retryMetricNames;
        }
    }
}
