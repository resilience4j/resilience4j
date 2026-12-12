/*
 *
 *  Copyright 2026 Robert Winkler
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
package io.github.resilience4j.retry.event;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.time.Duration;

import static io.github.resilience4j.retry.event.RetryEvent.Type;
import static org.assertj.core.api.Assertions.assertThat;

class RetryEventTest {

    @Test
    void testRetryOnErrorEvent() {
        RetryOnErrorEvent retryOnErrorEvent = new RetryOnErrorEvent("test", 2,
            new IOException("Bla"));
        assertThat(retryOnErrorEvent.getName()).isEqualTo("test");
        assertThat(retryOnErrorEvent.getNumberOfRetryAttempts()).isEqualTo(2);
        assertThat(retryOnErrorEvent.getEventType()).isEqualTo(Type.ERROR);
        assertThat(retryOnErrorEvent.getLastThrowable()).isInstanceOf(IOException.class);
        assertThat(retryOnErrorEvent.toString()).contains(
            "Retry 'test' recorded a failed retry attempt. Number of retry attempts: '2'. Giving up. Last exception was: 'java.io.IOException: Bla'.");
    }

    @Test
    void testRetryOnErrorEventWithNullLastThrowable() {
        RetryOnErrorEvent retryOnErrorEvent = new RetryOnErrorEvent("test", 2, null);
        assertThat(retryOnErrorEvent.getLastThrowable()).isNull();
        assertThat(retryOnErrorEvent.toString()).contains(
            "Retry 'test' recorded a failed retry attempt. Number of retry attempts: '2'. Giving up. Last exception was: 'null'.");
    }

    @Test
    void testRetryOnSuccessEvent() {
        RetryOnSuccessEvent retryOnSuccessEvent = new RetryOnSuccessEvent("test", 2,
            new IOException("Bla"));
        assertThat(retryOnSuccessEvent.getName()).isEqualTo("test");
        assertThat(retryOnSuccessEvent.getNumberOfRetryAttempts()).isEqualTo(2);
        assertThat(retryOnSuccessEvent.getEventType()).isEqualTo(Type.SUCCESS);
        assertThat(retryOnSuccessEvent.getLastThrowable()).isInstanceOf(IOException.class);
        assertThat(retryOnSuccessEvent.toString()).contains(
            "Retry 'test' recorded a successful retry attempt. Number of retry attempts: '2', Last exception was: 'java.io.IOException: Bla'.");
    }

    @Test
    void testRetryOnSuccessEventWithNullLastThrowable() {
        RetryOnSuccessEvent retryOnSuccessEvent = new RetryOnSuccessEvent("test", 2, null);
        assertThat(retryOnSuccessEvent.getLastThrowable()).isNull();
        assertThat(retryOnSuccessEvent.toString()).contains(
            "Retry 'test' recorded a successful retry attempt. Number of retry attempts: '2', Last exception was: 'null'.");
    }

    @Test
    void testRetryOnIgnoredErrorEvent() {
        RetryOnIgnoredErrorEvent retryOnIgnoredErrorEvent = new RetryOnIgnoredErrorEvent("test",
            new IOException("Bla"));
        assertThat(retryOnIgnoredErrorEvent.getName()).isEqualTo("test");
        assertThat(retryOnIgnoredErrorEvent.getNumberOfRetryAttempts()).isZero();
        assertThat(retryOnIgnoredErrorEvent.getEventType()).isEqualTo(Type.IGNORED_ERROR);
        assertThat(retryOnIgnoredErrorEvent.getLastThrowable()).isInstanceOf(IOException.class);
        assertThat(retryOnIgnoredErrorEvent.toString()).contains(
            "Retry 'test' recorded an error which has been ignored: 'java.io.IOException: Bla'.");
    }

    @Test
    void testRetryOnIgnoredErrorEventWithNullLastThrowable() {
        RetryOnIgnoredErrorEvent retryOnIgnoredErrorEvent = new RetryOnIgnoredErrorEvent("test", null);
        assertThat(retryOnIgnoredErrorEvent.getLastThrowable()).isNull();
        assertThat(retryOnIgnoredErrorEvent.toString()).contains(
            "Retry 'test' recorded an error which has been ignored: 'null'.");
    }

    @Test
    void testRetryOnRetryEvent() {
        RetryOnRetryEvent retryOnRetryEvent = new RetryOnRetryEvent("test", 2,
            new IOException("Bla"), 1234L);
        assertThat(retryOnRetryEvent.getName()).isEqualTo("test");
        assertThat(retryOnRetryEvent.getNumberOfRetryAttempts()).isEqualTo(2);
        assertThat(retryOnRetryEvent.getEventType()).isEqualTo(Type.RETRY);
        assertThat(retryOnRetryEvent.getLastThrowable()).isInstanceOf(IOException.class);
        assertThat(retryOnRetryEvent.getWaitInterval()).isEqualTo(Duration.ofMillis(1234L));
        assertThat(retryOnRetryEvent.toString()).contains(
            "Retry 'test', waiting PT1.234S until attempt '2'. Last attempt failed with exception 'java.io.IOException: Bla'.");
    }

    @Test
    void testRetryOnRetryEventWithNullLastThrowable() {
        RetryOnRetryEvent retryOnRetryEvent = new RetryOnRetryEvent("test", 2, null, 500L);
        assertThat(retryOnRetryEvent.getLastThrowable()).isNull();
        assertThat(retryOnRetryEvent.toString()).contains(
            "Retry 'test', waiting PT0.5S until attempt '2'. Last attempt failed with exception 'null'.");
    }

    @Test
    void testRetryOnRetryEventCapturesLastResult() {
        RetryOnRetryEvent retryOnRetryEvent = new RetryOnRetryEvent("test", 2, null, 500L,
            "tryAgain");
        assertThat(retryOnRetryEvent.getLastThrowable()).isNull();
        assertThat(retryOnRetryEvent.getLastResult()).isEqualTo("tryAgain");
    }

    @Test
    void testRetryOnRetryEventWithoutLastResult() {
        RetryOnRetryEvent retryOnRetryEvent = new RetryOnRetryEvent("test", 2,
            new IOException("Bla"), 1234L);
        assertThat(retryOnRetryEvent.getLastResult()).isNull();
    }

    @Test
    void testRetryOnRetryEventToStringReportsLastResult() {
        RetryOnRetryEvent retryOnRetryEvent = new RetryOnRetryEvent("test", 2, null, 500L,
            "tryAgain");
        assertThat(retryOnRetryEvent.toString()).contains(
            "Retry 'test', waiting PT0.5S until attempt '2'. Last attempt returned result 'tryAgain'.");
    }

    @Test
    void testRetryOnRetryEventToStringReportsNullResult() {
        RetryOnRetryEvent retryOnRetryEvent = new RetryOnRetryEvent("test", 2, null, 500L, null);
        assertThat(retryOnRetryEvent.toString()).contains(
            "Retry 'test', waiting PT0.5S until attempt '2'. Last attempt returned result 'null'.");
    }

    @Test
    void testRetryOnRetryEventToStringReportsExceptionWhenResultIsKnown() {
        RetryOnRetryEvent retryOnRetryEvent = new RetryOnRetryEvent("test", 2,
            new IOException("Bla"), 500L, null);
        assertThat(retryOnRetryEvent.toString()).contains(
            "Last attempt failed with exception 'java.io.IOException: Bla'.");
    }

}
