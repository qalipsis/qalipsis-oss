/*
 * QALIPSIS
 * Copyright (C) 2025 AERIS IT Solutions GmbH
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 *
 */

package io.qalipsis.api.scenario.descriptor

import io.qalipsis.api.steps.SingletonType
import java.time.Duration

/**
 * Options of the steps and keys of the retry policy, which are the same for all the steps.
 */
object CommonStepProperties {

    const val NAME = "name"
    const val TIMEOUT = "timeout"
    const val ITERATE = "iterate"
    const val RETRY = "retry"
    const val TAGS = "tags"
    const val REPORT = "report"
    const val SINGLETON = "singleton"

    /**
     * Options accepted by every step, unless its binder declares a property with the same name.
     */
    val DECLARATION = properties {
        value(NAME, String::class, "Name of the step, unique in the scenario", display = true)
        value(TIMEOUT, Duration::class, "Duration after which a non completed execution fails")
        obj(ITERATE, "Repetition of the step for each minion") {
            value("times", Long::class, "Number of executions", required = true)
            value("period", Duration::class, "Delay between two executions, defaults to 0")
            value("stopOnError", Boolean::class, "Stops the repetition after a failure, defaults to false")
        }
        any(RETRY, "Retry policy in case of failure: `none`, or an object with the key `backoff`")
        map(TAGS, "Tags of the factories where the step is executed", display = true)
        obj(REPORT, "Reporting of the step") {
            value("reportErrors", Boolean::class, "Marks the campaign as failed when the step fails, defaults to true")
        }
        obj(SINGLETON, "Distribution of the data of a step executed only once for all the minions") {
            value("type", SingletonType::class, "Strategy of distribution", required = true)
            value("bufferSize", Int::class, "Number of records to keep for the late minions, defaults to -1: no limit")
            value("idleTimeout", Duration::class, "Time to idle of a subscription, defaults to 0: no limit")
        }
    }

    /**
     * Keys of the retry policy `backoff`.
     */
    val BACKOFF_DECLARATION = properties {
        value("retries", Int::class, "Maximal number of retries, defaults to 3")
        value("delay", Duration::class, "Delay before the first retry, defaults to 1 second")
        value("multiplier", Double::class, "Factor applied to the delay after each retry, defaults to 1")
        value("maxDelay", Duration::class, "Maximal delay between two retries, defaults to 1 hour")
    }
}
