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

import io.qalipsis.api.scenario.ConfigurableScenarioSpecification
import io.qalipsis.api.scenario.ScenarioSpecification
import io.qalipsis.api.steps.StepSpecification

/**
 * Converts a step of a declarative scenario into a [StepSpecification], calling the same functions as a Kotlin scenario.
 *
 * The implementations are declared with the annotation [io.qalipsis.api.annotations.PluginComponent].
 */
interface StepBinder {

    /**
     * Key of the step in the document: `<namespace>.<function>` for the plugins, `<function>` for the core steps.
     */
    val type: String

    /**
     * Where the step is accepted.
     */
    val placement: Placement

    /**
     * Properties of the step, in addition to the [CommonStepProperties].
     */
    val properties: PropertiesDeclaration

    /**
     * Creates the specification as next of the [anchor].
     *
     * @param node properties of the step, already verified against [properties], without the [CommonStepProperties]
     */
    fun bind(anchor: StepAnchor, node: ObjectNode, context: BindingContext): StepSpecification<*, *, *>
}

/**
 * Positions accepted for a step.
 */
enum class Placement(val root: Boolean, val next: Boolean) {

    /**
     * Only as the first step of a chain.
     */
    ROOT(true, false),

    /**
     * Only after another step.
     */
    NEXT(false, true),

    BOTH(true, true)
}

/**
 * Element to which a step is added.
 */
sealed class StepAnchor {

    class Root(val scenario: ScenarioSpecification) : StepAnchor()

    class Next(val previous: StepSpecification<*, *, *>) : StepAnchor()
}

/**
 * Converts the key `scenario.defaults.<namespace>` into the default configuration of the steps of a plugin.
 *
 * The implementations are declared with the annotation [io.qalipsis.api.annotations.PluginComponent].
 */
interface ScenarioDefaultsBinder {

    val namespace: String

    val properties: PropertiesDeclaration

    /**
     * Applies the default configuration, before any step is created.
     */
    fun bind(scenario: ConfigurableScenarioSpecification, node: ObjectNode, context: BindingContext)
}
