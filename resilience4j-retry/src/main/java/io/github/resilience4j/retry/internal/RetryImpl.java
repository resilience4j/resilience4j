/*
 *
 *  Copyright 2016 Robert Winkler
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

import io.github.resilience4j.core.EventConsumer;
import io.github.resilience4j.core.EventProcessor;
import io.github.resilience4j.core.IntervalBiFunction;
import io.github.resilience4j.core.functions.CheckedConsumer;
import io.github.resilience4j.core.functions.Either;
import io.github.resilience4j.core.lang.Nullable;
import io.github.resilience4j.retry.MaxRetriesExceeded;
import io.github.resilience4j.retry.MaxRetriesExceededException;
import io.github.resilience4j.retry.Retry;
import io.github.resilience4j.retry.RetryConfig;
import io.github.resilience4j.retry.event.*;

import java.time.Duration;
import java.util.Collections;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.concurrent.atomic.LongAdder;
import java.util.function.BiConsumer;
import java.util.function.LongSupplier;
import java.util.function.Predicate;
import java.util.function.Supplier;

import static java.util.Objects.requireNonNull;

public class RetryImpl<T> implements Retry {


    /*package*/ static CheckedConsumer<Long> sleepFunction = Thread::sleep;
    private final Metrics metrics;
    private final RetryEventProcessor eventProcessor;
    @Nullable
    private final Predicate<T> resultPredicate;

    @Nullable
    private final BiConsumer<Integer, T> consumeResultBeforeRetryAttempt;

    private final String name;
    private final RetryConfig config;
    private final Map<String, String> tags;

    private final int maxAttempts;
    private final boolean failAfterMaxAttempts;
    private final IntervalBiFunction<T> intervalBiFunction;
    private final Predicate<Throwable> exceptionPredicate;
    private final LongAdder succeededAfterRetryCounter;
    private final LongAdder failedAfterRetryCounter;
    private final LongAdder succeededWithoutRetryCounter;
    private final LongAdder failedWithoutRetryCounter;
    private final LongAdder totalAttemptsCounter;

    private final LongSupplier nanoClock;
    private final LongAdder timedCallsCounter = new LongAdder();
    private final LongAdder totalCallDurationNanos = new LongAdder();
    private final LongAdder retriedCallsCounter = new LongAdder();
    private final LongAdder totalRetryDurationNanos = new LongAdder();
    private final LongAdder waitsCounter = new LongAdder();
    private final LongAdder totalWaitDurationNanos = new LongAdder();
    private final DurationSlidingWindow callDurations =
        new DurationSlidingWindow(DurationSlidingWindow.DEFAULT_SIZE);

    public RetryImpl(String name, RetryConfig config) {
        this(name, config, Collections.emptyMap());
    }

    public RetryImpl(String name, RetryConfig config, Map<String, String> tags) {
        this(name, config, tags, System::nanoTime);
    }

    /*package*/ RetryImpl(String name, RetryConfig config, Map<String, String> tags,
                          LongSupplier nanoClock) {
        this.nanoClock = requireNonNull(nanoClock, "nanoClock must not be null");
        this.name = name;
        this.config = config;
        this.tags = tags;
        this.maxAttempts = config.getMaxAttempts();
        this.failAfterMaxAttempts = config.isFailAfterMaxAttempts();
        this.intervalBiFunction = config.getIntervalBiFunction();
        this.exceptionPredicate = config.getExceptionPredicate();
        this.resultPredicate = config.getResultPredicate();
        this.consumeResultBeforeRetryAttempt = config.getConsumeResultBeforeRetryAttempt();
        this.metrics = this.new RetryMetrics();
        this.eventProcessor = new RetryEventProcessor();
        succeededAfterRetryCounter = new LongAdder();
        failedAfterRetryCounter = new LongAdder();
        succeededWithoutRetryCounter = new LongAdder();
        failedWithoutRetryCounter = new LongAdder();
        totalAttemptsCounter = new LongAdder();
    }

    public static void setSleepFunction(CheckedConsumer<Long> sleepFunction) {
        RetryImpl.sleepFunction = sleepFunction;
    }

    /**
     * {@inheritDoc}
     */
    @Override
    public String getName() {
        return name;
    }

    @Override
    @SuppressWarnings("unchecked")
    public Context context() {
        return new ContextImpl();
    }

    @Override
    @SuppressWarnings("unchecked")
    public AsyncContext asyncContext() {
        return new AsyncContextImpl();
    }

    @Override
    public RetryConfig getRetryConfig() {
        return config;
    }

    public Map<String, String> getTags() {
        return tags;
    }

    private void publishRetryEvent(Supplier<RetryEvent> event) {
        if (eventProcessor.hasConsumers()) {
            eventProcessor.consumeEvent(event.get());
        }
    }

    @Override
    public EventPublisher getEventPublisher() {
        return eventProcessor;
    }

    /**
     * {@inheritDoc}
     */
    @Override
    public Metrics getMetrics() {
        return this.metrics;
    }

    /**
     * Measures a single call across all of its attempts. Each Context owns one, so it is used
     * by one call at a time; the atomics only make the end-of-call recording safe when an async
     * call completes on another thread.
     */
    private final class CallTimer {

        private final long startNanos = nanoClock.getAsLong();
        private final AtomicBoolean finished = new AtomicBoolean(false);
        private volatile long firstAttemptEndNanos = -1L;
        private volatile boolean retried;

        /** Called whenever an attempt fails or returns a result that has to be retried. */
        void onAttemptFailed() {
            if (firstAttemptEndNanos < 0) {
                firstAttemptEndNanos = nanoClock.getAsLong();
            }
        }

        /** Called when a wait before the next attempt is made. */
        void onWait(long intervalMillis) {
            if (intervalMillis < 0) {
                return;
            }
            retried = true;
            waitsCounter.increment();
            totalWaitDurationNanos.add(TimeUnit.MILLISECONDS.toNanos(intervalMillis));
        }

        /** Called once when the call returns or throws. Later calls are ignored. */
        void onFinished() {
            if (!finished.compareAndSet(false, true)) {
                return;
            }
            long endNanos = nanoClock.getAsLong();
            long callNanos = endNanos - startNanos;
            timedCallsCounter.increment();
            totalCallDurationNanos.add(callNanos);
            callDurations.record(callNanos);
            if (retried && firstAttemptEndNanos >= 0) {
                retriedCallsCounter.increment();
                totalRetryDurationNanos.add(endNanos - firstAttemptEndNanos);
            }
        }
    }

    public final class ContextImpl implements Retry.Context<T> {

        private final AtomicInteger numOfAttempts = new AtomicInteger(0);
        private final AtomicReference<Exception> lastException = new AtomicReference<>();
        private final AtomicReference<RuntimeException> lastRuntimeException = new AtomicReference<>();
        private final CallTimer callTimer = new CallTimer();

        private ContextImpl() {
        }

        @Override
        public void onComplete() {
            callTimer.onFinished();
            totalAttemptsCounter.increment();
            int currentNumOfAttempts = numOfAttempts.get();
            if (currentNumOfAttempts > 0 && currentNumOfAttempts < maxAttempts) {
                succeededAfterRetryCounter.increment();
                Throwable throwable = Optional.ofNullable(lastException.get())
                    .orElse(lastRuntimeException.get());
                publishRetryEvent(
                    () -> new RetryOnSuccessEvent(getName(), currentNumOfAttempts, throwable));
            } else {
                if (currentNumOfAttempts >= maxAttempts) {
                    failedAfterRetryCounter.increment();
                    Throwable throwable = Optional.ofNullable(lastException.get())
                        .or(() -> Optional.ofNullable(lastRuntimeException.get()))
                        .filter(p -> !failAfterMaxAttempts)
                        .orElse(new MaxRetriesExceeded(
                            "max retries is reached out for the result predicate check"
                        ));
                    publishRetryEvent(() -> new RetryOnErrorEvent(name, currentNumOfAttempts, throwable));

                    if (failAfterMaxAttempts) {
                        throw MaxRetriesExceededException.createMaxRetriesExceededException(RetryImpl.this);
                    }
                } else {
                    succeededWithoutRetryCounter.increment();
                }
            }
        }

        @Override
        public boolean onResult(T result) {
            if (null != resultPredicate && resultPredicate.test(result)) {
                callTimer.onAttemptFailed();
                totalAttemptsCounter.increment();
                int currentNumOfAttempts = numOfAttempts.incrementAndGet();
                if (currentNumOfAttempts >= maxAttempts) {
                    return false;
                }

                if (consumeResultBeforeRetryAttempt != null) {
                    consumeResultBeforeRetryAttempt.accept(currentNumOfAttempts, result);
                }
                waitIntervalAfterRuntimeException(currentNumOfAttempts, Either.right(result));
                return true;
            }

            return false;
        }

        @Override
        public void onError(Exception exception) throws Exception {
            totalAttemptsCounter.increment();
            if (exceptionPredicate.test(exception)) {
                lastException.set(exception);
                throwOrSleepAfterException();
            } else {
                failedWithoutRetryCounter.increment();
                publishRetryEvent(() -> new RetryOnIgnoredErrorEvent(getName(), exception));
                callTimer.onFinished();
                throw exception;
            }
        }

        @Override
        public void onRuntimeError(RuntimeException runtimeException) {
            totalAttemptsCounter.increment();
            if (exceptionPredicate.test(runtimeException)) {
                lastRuntimeException.set(runtimeException);
                throwOrSleepAfterRuntimeException();
            } else {
                failedWithoutRetryCounter.increment();
                publishRetryEvent(() -> new RetryOnIgnoredErrorEvent(getName(), runtimeException));
                callTimer.onFinished();
                throw runtimeException;
            }
        }

        private void throwOrSleepAfterException() throws Exception {
            callTimer.onAttemptFailed();
            int currentNumOfAttempts = numOfAttempts.incrementAndGet();
            Exception throwable = lastException.get();
            if (currentNumOfAttempts >= maxAttempts) {
                failedAfterRetryCounter.increment();
                publishRetryEvent(
                    () -> new RetryOnErrorEvent(getName(), currentNumOfAttempts, throwable));
                callTimer.onFinished();
                throw throwable;
            } else {
                waitIntervalAfterException(currentNumOfAttempts, Either.left(throwable));
            }
        }

        private void throwOrSleepAfterRuntimeException() {
            callTimer.onAttemptFailed();
            int currentNumOfAttempts = numOfAttempts.incrementAndGet();
            RuntimeException throwable = lastRuntimeException.get();
            if (currentNumOfAttempts >= maxAttempts) {
                failedAfterRetryCounter.increment();
                publishRetryEvent(
                    () -> new RetryOnErrorEvent(getName(), currentNumOfAttempts, throwable));
                callTimer.onFinished();
                throw throwable;
            } else {
                waitIntervalAfterRuntimeException(currentNumOfAttempts, Either.left(throwable));
            }
        }

        private void waitIntervalAfterException(int currentNumOfAttempts, Either<Throwable, T> either) throws Exception{
            // wait interval until the next attempt should start
            long interval = intervalBiFunction.apply(numOfAttempts.get(), either);

            if (interval < 0) {
                publishRetryEvent(() -> new RetryOnErrorEvent(getName(), currentNumOfAttempts, either.swap().getOrNull()));
            } else {
                publishRetryEvent(() -> new RetryOnRetryEvent(getName(), currentNumOfAttempts, either.swap().getOrNull(), interval));
            }

            try {
                sleepFunction.accept(interval);
                callTimer.onWait(interval);
            } catch (InterruptedException ex) {
                Thread.currentThread().interrupt();
                callTimer.onFinished();
                throw lastException.get();
            } catch (Throwable ex) {
                callTimer.onFinished();
                throw lastException.get();
            }
        }

        private void waitIntervalAfterRuntimeException(int currentNumOfAttempts, Either<Throwable, T> either) {
            // wait interval until the next attempt should start
            long interval = intervalBiFunction.apply(numOfAttempts.get(), either);

            if (interval < 0) {
                publishRetryEvent(() -> new RetryOnErrorEvent(getName(), currentNumOfAttempts, either.swap().getOrNull()));
            } else {
                publishRetryEvent(() -> new RetryOnRetryEvent(getName(), currentNumOfAttempts, either.swap().getOrNull(), interval));
            }

            try {
                sleepFunction.accept(interval);
                callTimer.onWait(interval);
            } catch (InterruptedException ex) {
                Thread.currentThread().interrupt();
                callTimer.onFinished();
                RuntimeException last = lastRuntimeException.get();
                if (last != null) {
                    throw last;
                }
                CancellationException cancellationException = new CancellationException(
                    "Thread was interrupted during retry wait interval");
                cancellationException.initCause(ex);
                throw cancellationException;
            }
            catch (Throwable ex) {
                callTimer.onFinished();
                RuntimeException last = lastRuntimeException.get();
                if (last != null) {
                    throw last;
                }
                throw new IllegalStateException("Unexpected exception during retry wait interval", ex);
            }
        }

    }

    public final class AsyncContextImpl implements Retry.AsyncContext<T> {

        private final AtomicInteger numOfAttempts = new AtomicInteger(0);
        private final AtomicReference<Throwable> lastException = new AtomicReference<>();
        private final CallTimer callTimer = new CallTimer();

        @Override
        public void onComplete() {
            callTimer.onFinished();
            totalAttemptsCounter.increment();
            int currentNumOfAttempts = numOfAttempts.get();
            if (currentNumOfAttempts > 0 && currentNumOfAttempts < maxAttempts) {
                succeededAfterRetryCounter.increment();
                publishRetryEvent(
                    () -> new RetryOnSuccessEvent(name, currentNumOfAttempts, lastException.get()));
            } else {
                if (currentNumOfAttempts >= maxAttempts) {
                    failedAfterRetryCounter.increment();
                    Throwable throwable = Optional.ofNullable(lastException.get())
                        .filter(p -> !failAfterMaxAttempts)
                        .orElse(new MaxRetriesExceeded(
                            "max retries is reached out for the result predicate check"
                        ));

                    publishRetryEvent(() -> new RetryOnErrorEvent(name, currentNumOfAttempts, throwable));

                    if (failAfterMaxAttempts) {
                        throw MaxRetriesExceededException.createMaxRetriesExceededException(RetryImpl.this);
                    }
                } else {
                    succeededWithoutRetryCounter.increment();

                }
            }
        }

        @Override
        public long onError(Throwable throwable) {
            totalAttemptsCounter.increment();
            // Handle the case if the completable future throw CompletionException wrapping the original exception
            // where original exception is the one to retry not the CompletionException.
            if (throwable instanceof CompletionException || throwable instanceof ExecutionException) {
                Throwable cause = throwable.getCause();
                return handleThrowable(cause);
            } else {
                return handleThrowable(throwable);
            }

        }

        private long handleThrowable(Throwable throwable) {
            if (!exceptionPredicate.test(throwable)) {
                failedWithoutRetryCounter.increment();
                publishRetryEvent(() -> new RetryOnIgnoredErrorEvent(getName(), throwable));
                callTimer.onFinished();
                return -1;
            }
            return handleOnError(throwable);
        }

        private long handleOnError(Throwable throwable) {
            callTimer.onAttemptFailed();
            lastException.set(throwable);
            int attempt = numOfAttempts.incrementAndGet();
            if (attempt >= maxAttempts) {
                failedAfterRetryCounter.increment();
                publishRetryEvent(() -> new RetryOnErrorEvent(name, attempt, throwable));
                callTimer.onFinished();
                return -1;
            }

            long interval = intervalBiFunction.apply(attempt, Either.left(throwable));

            if (interval < 0) {
                publishRetryEvent(() -> new RetryOnErrorEvent(getName(), attempt, throwable));
                callTimer.onFinished();
            } else {
                publishRetryEvent(() -> new RetryOnRetryEvent(getName(), attempt, throwable, interval));
                callTimer.onWait(interval);
            }

            return interval;
        }

        @Override
        public long onResult(T result) {
            if (null != resultPredicate && resultPredicate.test(result)) {
                callTimer.onAttemptFailed();
                totalAttemptsCounter.increment();
                int currentNumOfAttempts = numOfAttempts.incrementAndGet();
                if (currentNumOfAttempts >= maxAttempts) {
                    return -1;
                }

                if(consumeResultBeforeRetryAttempt != null){
                    consumeResultBeforeRetryAttempt.accept(currentNumOfAttempts, result);
                }
                Long interval = intervalBiFunction.apply(currentNumOfAttempts, Either.right(result));
                publishRetryEvent(() -> new RetryOnRetryEvent(getName(), currentNumOfAttempts, null, interval));
                callTimer.onWait(interval);
                return interval;
            }

            return -1;
        }
    }

    public final class RetryMetrics implements Metrics {

        private RetryMetrics() {
        }

        @Override
        public long getNumberOfSuccessfulCallsWithoutRetryAttempt() {
            return succeededWithoutRetryCounter.longValue();
        }

        @Override
        public long getNumberOfFailedCallsWithoutRetryAttempt() {
            return failedWithoutRetryCounter.longValue();
        }

        @Override
        public long getNumberOfSuccessfulCallsWithRetryAttempt() {
            return succeededAfterRetryCounter.longValue();
        }

        @Override
        public long getNumberOfFailedCallsWithRetryAttempt() {
            return failedAfterRetryCounter.longValue();
        }

        @Override
        public long getNumberOfTotalCalls() {
            return totalAttemptsCounter.longValue();
        }

        @Override
        public long getNumberOfTimedCalls() {
            return timedCallsCounter.longValue();
        }

        @Override
        public Duration getTotalCallDuration() {
            return Duration.ofNanos(totalCallDurationNanos.longValue());
        }

        @Override
        public Duration getCallDurationPercentile(double percentile) {
            return Duration.ofNanos(callDurations.percentile(percentile));
        }

        @Override
        public long getNumberOfRetriedCalls() {
            return retriedCallsCounter.longValue();
        }

        @Override
        public Duration getTotalRetryDuration() {
            return Duration.ofNanos(totalRetryDurationNanos.longValue());
        }

        @Override
        public long getNumberOfWaits() {
            return waitsCounter.longValue();
        }

        @Override
        public Duration getTotalWaitDuration() {
            return Duration.ofNanos(totalWaitDurationNanos.longValue());
        }
    }

    private class RetryEventProcessor extends EventProcessor<RetryEvent> implements
        EventConsumer<RetryEvent>, EventPublisher {

        @Override
        public void consumeEvent(RetryEvent event) {
            super.processEvent(event);
        }

        @Override
        public EventPublisher onRetry(EventConsumer<RetryOnRetryEvent> onRetryEventConsumer) {
            registerConsumer(RetryOnRetryEvent.class.getName(), onRetryEventConsumer);
            return this;
        }

        @Override
        public EventPublisher onSuccess(EventConsumer<RetryOnSuccessEvent> onSuccessEventConsumer) {
            registerConsumer(RetryOnSuccessEvent.class.getName(), onSuccessEventConsumer);
            return this;
        }

        @Override
        public EventPublisher onError(EventConsumer<RetryOnErrorEvent> onErrorEventConsumer) {
            registerConsumer(RetryOnErrorEvent.class.getName(), onErrorEventConsumer);
            return this;
        }

        @Override
        public EventPublisher onIgnoredError(
            EventConsumer<RetryOnIgnoredErrorEvent> onIgnoredErrorEventConsumer) {
            registerConsumer(RetryOnIgnoredErrorEvent.class.getName(), onIgnoredErrorEventConsumer);
            return this;
        }
    }
}
