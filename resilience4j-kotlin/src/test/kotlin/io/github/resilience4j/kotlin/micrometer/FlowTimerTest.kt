/*
 *
 *  Copyright 2023: Mariusz Kopylec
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
import io.github.resilience4j.micrometer.TimerAssertions.thenFailureTimed
import io.github.resilience4j.micrometer.TimerAssertions.thenSuccessTimed
import io.micrometer.core.instrument.MeterRegistry
import io.micrometer.core.instrument.simple.SimpleMeterRegistry
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.asFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.take
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import org.assertj.core.api.BDDAssertions.failBecauseExceptionWasNotThrown
import org.assertj.core.api.BDDAssertions.then
import org.junit.jupiter.api.Test
import java.util.concurrent.TimeUnit

class FlowTimerTest {

    @Test
    fun `should time successful flow`() {
        runBlocking {
            val messages = listOf("Hello! 1", "Hello! 1", "Hello! 2")
            val registry: MeterRegistry = SimpleMeterRegistry()
            val timer = Timer.of("timer 1", registry)
            val result = messages.asFlow()
                .timer(timer)
                .toList()

            then(result).containsExactlyInAnyOrderElementsOf(messages)
            thenSuccessTimed(registry, timer)
        }
    }

    @Test
    fun `should time failed flow`() {
        runBlocking {
            val exception = IllegalStateException()
            val registry: MeterRegistry = SimpleMeterRegistry()
            val timer = Timer.of("timer 1", registry, TimerConfig {
                onFailureTagResolver {
                    then(it).isEqualTo(exception)
                    it.toString()
                }
            })
            try {
                flow<Any> {
                    delay(0)
                    throw exception
                }.timer(timer).toList()

                failBecauseExceptionWasNotThrown<Nothing>(exception::class.java)
            } catch (e: Exception) {
                thenFailureTimed(registry, timer, e)
            }
        }
    }

    @Test
    fun `should time flow stopped by the collector as successful`() {
        runBlocking {
            val registry: MeterRegistry = SimpleMeterRegistry()
            val timer = Timer.of("timer 1", registry)
            val source = flow {
                repeat(3) {
                    emit(it)
                }
            }

            val first = source.timer(timer).first()
            thenSuccessTimed(registry, timer)

            val taken = source.timer(timer).take(2).toList()
            thenSuccessTimed(registry, timer)

            then(first).isZero()
            then(taken).containsExactly(0, 1)
        }
    }

    @Test
    fun `should time each collection of the same flow separately`() {
        runBlocking {
            val registry: MeterRegistry = SimpleMeterRegistry()
            val timer = Timer.of("timer 1", registry)
            val timedFlow = flow {
                delay(400)
                emit("Hello")
            }.timer(timer)

            val firstCollection = async { timedFlow.toList() }
            delay(200)
            val secondCollection = async { timedFlow.toList() }
            firstCollection.await()
            secondCollection.await()

            val meter = registry.get(timer.timerConfig.metricNames).timer()
            then(meter.count()).isEqualTo(2)
            then(meter.totalTime(TimeUnit.MILLISECONDS)).isGreaterThanOrEqualTo(800.0)
        }
    }
}
