package io.github.resilience4j.retry.utils;

public class MetricNames {

    public static final String DEFAULT_PREFIX = "resilience4j.retry";
    public static final String DEFAULT_PREFIX_ASYNC = "resilience4j.asyncRetry";
    public static final String SUCCESSFUL_CALLS_WITHOUT_RETRY = "successful_calls_without_retry";
    public static final String SUCCESSFUL_CALLS_WITH_RETRY = "successful_calls_with_retry";
    public static final String FAILED_CALLS_WITHOUT_RETRY = "failed_calls_without_retry";
    public static final String FAILED_CALLS_WITH_RETRY = "failed_calls_with_retry";
    public static final String CALL_DURATION_TOTAL_MS = "call_duration_total_ms";
    public static final String CALL_DURATION_AVERAGE_MS = "call_duration_average_ms";
    public static final String CALL_DURATION_P50_MS = "call_duration_p50_ms";
    public static final String CALL_DURATION_P95_MS = "call_duration_p95_ms";
    public static final String RETRIES_DURATION_TOTAL_MS = "retries_duration_total_ms";
    public static final String RETRIES_DURATION_AVERAGE_MS = "retries_duration_average_ms";
    public static final String WAIT_DURATION_TOTAL_MS = "wait_duration_total_ms";
    public static final String WAIT_DURATION_AVERAGE_MS = "wait_duration_average_ms";
}
