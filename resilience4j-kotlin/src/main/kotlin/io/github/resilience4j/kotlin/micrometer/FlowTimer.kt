/*
 *
 *  Copyright 2023 Mariusz Kopylec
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
package io.github.resilience4j.kotlin.micrometer

import io.github.resilience4j.micrometer.Timer
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.onCompletion
import kotlin.coroutines.cancellation.CancellationException

/**
 * Times every collection of the flow with its own [Timer.Context].
 *
 * A flow that is cancelled, or stopped early by the collector with e.g. `first()` or `take()`,
 * is timed as successful, the same way the Reactor and RxJava timer operators handle a cancelled subscription.
 */
fun <T> Flow<T>.timer(timer: Timer): Flow<T> = flow {
    val context = timer.createContext()
    emitAll(this@timer.onCompletion { throwable ->
        when (throwable) {
            null, is CancellationException -> context.onSuccess()
            else -> context.onFailure(throwable)
        }
    })
}
