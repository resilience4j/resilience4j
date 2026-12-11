/*
 * Copyright 2026 Ingyu Hwang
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

package io.github.resilience4j.metrics;

import com.codahale.metrics.MetricRegistry;
import io.github.resilience4j.retry.Retry;
import io.github.resilience4j.test.HelloWorldException;
import io.github.resilience4j.test.HelloWorldService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static io.github.resilience4j.retry.utils.MetricNames.CALL_DURATION_AVERAGE_MS;
import static io.github.resilience4j.retry.utils.MetricNames.CALL_DURATION_P50_MS;
import static io.github.resilience4j.retry.utils.MetricNames.CALL_DURATION_P95_MS;
import static io.github.resilience4j.retry.utils.MetricNames.CALL_DURATION_TOTAL_MS;
import static io.github.resilience4j.retry.utils.MetricNames.FAILED_CALLS_WITH_RETRY;
import static io.github.resilience4j.retry.utils.MetricNames.RETRIES_DURATION_AVERAGE_MS;
import static io.github.resilience4j.retry.utils.MetricNames.RETRIES_DURATION_TOTAL_MS;
import static io.github.resilience4j.retry.utils.MetricNames.WAIT_DURATION_AVERAGE_MS;
import static io.github.resilience4j.retry.utils.MetricNames.WAIT_DURATION_TOTAL_MS;
import static io.github.resilience4j.retry.utils.MetricNames.FAILED_CALLS_WITHOUT_RETRY;
import static io.github.resilience4j.retry.utils.MetricNames.SUCCESSFUL_CALLS_WITH_RETRY;
import static io.github.resilience4j.retry.utils.MetricNames.SUCCESSFUL_CALLS_WITHOUT_RETRY;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.BDDMockito.given;
import static org.mockito.BDDMockito.then;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;

public abstract class AbstractRetryMetricsTest {

    private MetricRegistry metricRegistry;
    private HelloWorldService helloWorldService;

    @BeforeEach
    public void setUp() {
        metricRegistry = new MetricRegistry();
        helloWorldService = mock(HelloWorldService.class);
    }

    protected abstract Retry givenMetricRegistry(String prefix, MetricRegistry metricRegistry);

    protected abstract Retry givenMetricRegistry(MetricRegistry metricRegistry);

    @Test
    public void shouldRegisterMetricsWithoutRetry() throws Throwable {
        Retry retry = givenMetricRegistry(metricRegistry);
        given(helloWorldService.returnHelloWorld()).willReturn("Hello world");

        String value = retry.executeSupplier(helloWorldService::returnHelloWorld);

        assertThat(value).isEqualTo("Hello world");
        then(helloWorldService).should(times(1)).returnHelloWorld();
        assertThat(metricRegistry.getMetrics()).hasSize(12);
        assertThat(metricRegistry.getGauges()
            .get("resilience4j.retry.testName." + SUCCESSFUL_CALLS_WITH_RETRY).getValue())
            .isEqualTo(0L);
        assertThat(metricRegistry.getGauges()
            .get("resilience4j.retry.testName." + SUCCESSFUL_CALLS_WITHOUT_RETRY).getValue())
            .isEqualTo(1L);
        assertThat(
            metricRegistry.getGauges().get("resilience4j.retry.testName." + FAILED_CALLS_WITH_RETRY)
                .getValue()).isEqualTo(0L);
        assertThat(metricRegistry.getGauges()
            .get("resilience4j.retry.testName." + FAILED_CALLS_WITHOUT_RETRY).getValue())
            .isEqualTo(0L);
    }

    @Test
    public void shouldRegisterMetricsWithRetry() throws Throwable {
        Retry retry = givenMetricRegistry(metricRegistry);
        given(helloWorldService.returnHelloWorld())
            .willThrow(new HelloWorldException())
            .willReturn("Hello world")
            .willThrow(new HelloWorldException())
            .willThrow(new HelloWorldException())
            .willThrow(new HelloWorldException());
        String value1 = retry.executeSupplier(helloWorldService::returnHelloWorld);

        try {
            Retry.decorateSupplier(retry, helloWorldService::returnHelloWorld).get();
        } catch (Exception ignored) {
        }

        assertThat(value1).isEqualTo("Hello world");
        then(helloWorldService).should(times(5)).returnHelloWorld();
        assertThat(metricRegistry.getMetrics()).hasSize(12);
        assertThat(metricRegistry.getGauges()
            .get("resilience4j.retry.testName." + SUCCESSFUL_CALLS_WITH_RETRY).getValue())
            .isEqualTo(1L);
        assertThat(metricRegistry.getGauges()
            .get("resilience4j.retry.testName." + SUCCESSFUL_CALLS_WITHOUT_RETRY).getValue())
            .isEqualTo(0L);
        assertThat(
            metricRegistry.getGauges().get("resilience4j.retry.testName." + FAILED_CALLS_WITH_RETRY)
                .getValue()).isEqualTo(1L);
        assertThat(metricRegistry.getGauges()
            .get("resilience4j.retry.testName." + FAILED_CALLS_WITHOUT_RETRY).getValue())
            .isEqualTo(0L);
    }

    @Test
    public void shouldUseCustomPrefix() throws Throwable {
        Retry retry = givenMetricRegistry("testPrefix", metricRegistry);
        given(helloWorldService.returnHelloWorld()).willReturn("Hello world");

        String value = retry.executeSupplier(helloWorldService::returnHelloWorld);

        assertThat(value).isEqualTo("Hello world");
        then(helloWorldService).should(times(1)).returnHelloWorld();
        assertThat(metricRegistry.getMetrics()).hasSize(12);
        assertThat(
            metricRegistry.getGauges().get("testPrefix.testName." + SUCCESSFUL_CALLS_WITH_RETRY)
                .getValue()).isEqualTo(0L);
        assertThat(
            metricRegistry.getGauges().get("testPrefix.testName." + SUCCESSFUL_CALLS_WITHOUT_RETRY)
                .getValue()).isEqualTo(1L);
        assertThat(metricRegistry.getGauges().get("testPrefix.testName." + FAILED_CALLS_WITH_RETRY)
            .getValue()).isEqualTo(0L);
        assertThat(
            metricRegistry.getGauges().get("testPrefix.testName." + FAILED_CALLS_WITHOUT_RETRY)
                .getValue()).isEqualTo(0L);
    }

    @Test
    public void shouldRegisterDurationGauges() throws Throwable {
        Retry retry = givenMetricRegistry(metricRegistry);
        given(helloWorldService.returnHelloWorld())
            .willThrow(new HelloWorldException())
            .willReturn("Hello world");

        String value = retry.executeSupplier(helloWorldService::returnHelloWorld);

        assertThat(value).isEqualTo("Hello world");
        String prefix = "resilience4j.retry.testName.";
        // subclasses configure different waits (150ms or the 500ms default), so read it back
        double waitMillis = ((Number) retry.getRetryConfig().getIntervalBiFunction().apply(1, null))
            .doubleValue();
        assertThat(gauge(prefix + WAIT_DURATION_TOTAL_MS)).isEqualTo(waitMillis);
        assertThat(gauge(prefix + WAIT_DURATION_AVERAGE_MS)).isEqualTo(waitMillis);
        assertThat(gauge(prefix + CALL_DURATION_TOTAL_MS)).isGreaterThanOrEqualTo(waitMillis);
        assertThat(gauge(prefix + CALL_DURATION_AVERAGE_MS))
            .isEqualTo(gauge(prefix + CALL_DURATION_TOTAL_MS));
        assertThat(gauge(prefix + CALL_DURATION_P50_MS))
            .isEqualTo(gauge(prefix + CALL_DURATION_TOTAL_MS));
        assertThat(gauge(prefix + CALL_DURATION_P95_MS))
            .isEqualTo(gauge(prefix + CALL_DURATION_TOTAL_MS));
        assertThat(gauge(prefix + RETRIES_DURATION_TOTAL_MS)).isGreaterThanOrEqualTo(waitMillis);
        assertThat(gauge(prefix + RETRIES_DURATION_AVERAGE_MS))
            .isEqualTo(gauge(prefix + RETRIES_DURATION_TOTAL_MS));
    }

    private double gauge(String name) {
        return (Double) metricRegistry.getGauges().get(name).getValue();
    }
}
