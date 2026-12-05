/*
 *
 *  Copyright 2026 Resilience4j contributors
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
package io.github.resilience4j.circuitbreaker;

import io.github.resilience4j.core.lang.Nullable;

import java.util.concurrent.TimeUnit;

/**
 * Completion callbacks for a call admitted by a circuit breaker. Pass the permit along with the
 * call, including across asynchronous boundaries. Invoke one callback when the call finishes.
 * A permit may be shared by calls admitted in the same state.
 */
public interface CircuitBreakerPermit {

    /** Returns an unused permission to the state that admitted the call. */
    void releasePermission();

    /**
     * Records a successful call.
     *
     * @param duration     the elapsed time duration of the call
     * @param durationUnit the duration unit
     */
    void onSuccess(long duration, TimeUnit durationUnit);

    /**
     * Classifies the exception and returns the permission if the exception is ignored.
     *
     * @param duration     the elapsed time duration of the call
     * @param durationUnit the duration unit
     * @param throwable    the throwable which must be recorded
     */
    void onError(long duration, TimeUnit durationUnit, Throwable throwable);

    /**
     * Classifies the result using the circuit breaker's configured predicate.
     *
     * @param duration     the elapsed time duration of the call
     * @param durationUnit the duration unit
     * @param result       the result of the protected function
     */
    void onResult(long duration, TimeUnit durationUnit, @Nullable Object result);
}
