/*
 * QALIPSIS
 * Copyright (C) 2026 AERIS IT Solutions GmbH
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

package io.qalipsis.api.scenario.descriptor.steps

import io.qalipsis.api.scenario.descriptor.BindingContext
import io.qalipsis.api.scenario.descriptor.ObjectNode
import io.qalipsis.api.scenario.descriptor.Placement
import io.qalipsis.api.scenario.descriptor.StepAnchor
import io.qalipsis.api.scenario.descriptor.StepBinder
import io.qalipsis.api.steps.StepSpecification

/**
 * Step whose output can be of any type, since the types are only known at runtime in the declarative scenarios.
 */
internal typealias AnyStep = StepSpecification<*, Any?, *>

/**
 * Binder of a step that can only follow another one.
 */
internal abstract class NextStepBinder(final override val type: String) : StepBinder {

    final override val placement = Placement.NEXT

    final override fun bind(anchor: StepAnchor, node: ObjectNode, context: BindingContext): StepSpecification<*, *, *> =
        bind((anchor as StepAnchor.Next).previous.asAny(), node, context)

    /**
     * Creates the specification as next of [previous].
     */
    protected abstract fun bind(previous: AnyStep, node: ObjectNode, context: BindingContext): StepSpecification<*, *, *>
}

@Suppress("UNCHECKED_CAST")
internal fun StepSpecification<*, *, *>.asAny(): AnyStep = this as AnyStep
