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

package io.qalipsis.api.scenario.descriptor.expression

import io.micronaut.core.annotation.Introspected
import io.qalipsis.api.context.StepContext

/**
 * Read-only view on a [StepContext], for the variable `context` of the expressions, for example `context.minionId`.
 */
@Introspected
class StepContextView(private val context: StepContext<*, *>) {

    val minionId: String get() = context.minionId

    val scenarioName: String get() = context.scenarioName

    val stepName: String get() = context.stepName

    val stepIterationIndex: Long get() = context.stepIterationIndex

    // Without the explicit name, the property is seen as `tail` by the introspection.
    @get:JvmName("getIsTail")
    val isTail: Boolean get() = context.isTail

    val tags: Map<String, String> get() = context.toEventTags()
}
