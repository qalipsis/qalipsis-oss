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

import io.qalipsis.api.annotations.PluginComponent
import io.qalipsis.api.steps.StepSpecification
import io.qalipsis.api.steps.stage

/**
 * Binder of the groups of steps. The common options apply to the whole group.
 */
@PluginComponent
internal class StageBinder : StepBinder {

    override val type = "stage"

    override val placement = Placement.BOTH

    override val properties = properties {
        steps(STEPS, "Steps of the group", required = true, shorthand = true)
    }

    @Suppress("UNCHECKED_CAST")
    override fun bind(anchor: StepAnchor, node: ObjectNode, context: BindingContext): StepSpecification<*, *, *> {
        val steps = node.required(STEPS)
        return when (anchor) {
            is StepAnchor.Root -> anchor.scenario.stage {
                context.bindSteps(StepAnchor.Root(this), steps) as StepSpecification<*, Any?, *>
            }

            is StepAnchor.Next -> (anchor.previous as StepSpecification<*, Any?, *>).stage {
                context.bindSteps(StepAnchor.Next(this), steps) as StepSpecification<*, Any?, *>
            }
        }
    }

    private companion object {
        const val STEPS = "steps"
    }
}
