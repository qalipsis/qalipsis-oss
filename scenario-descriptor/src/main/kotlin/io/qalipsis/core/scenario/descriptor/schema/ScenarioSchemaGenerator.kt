/*
 * QALIPSIS
 * Copyright (C) 2022 AERIS IT Solutions GmbH
 *
 * This program is dual-licensed: you may use, modify and distribute it under the terms of either
 *
 *   1. the GNU Affero General Public License as published by the Free Software Foundation,
 *      either version 3 of the License, or (at your option) any later version; or
 *   2. a commercial license agreement concluded with AERIS IT Solutions GmbH.
 *
 * Under the GNU Affero General Public License, this program is distributed in the hope that it
 * will be useful, but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
 * GNU Affero General Public License for more details.
 *
 * You should have received a copy of the GNU Affero General Public License
 * along with this program.  If not, see <http://www.gnu.org/licenses/>.
 * For the commercial license, see LICENSE-COMMERCIAL.md at the root of the repository.
 *
 */

package io.qalipsis.core.scenario.descriptor.schema

import com.fasterxml.jackson.databind.ObjectMapper
import io.qalipsis.api.scenario.descriptor.CommonStepProperties
import io.qalipsis.api.scenario.descriptor.PropertiesDeclaration
import io.qalipsis.api.scenario.descriptor.PropertyDeclaration
import io.qalipsis.api.scenario.descriptor.ScenarioDefaultsBinder
import io.qalipsis.api.scenario.descriptor.StepBinder
import io.qalipsis.api.scenario.descriptor.expression.ExpressionEngine
import io.qalipsis.core.scenario.ScenarioSchemaProvider
import io.qalipsis.core.scenario.descriptor.binding.ExecutionProfileBinding
import io.qalipsis.core.scenario.descriptor.binding.ScenarioBindingContext
import io.qalipsis.core.scenario.descriptor.configuration.ConfigurationDeclaration
import io.qalipsis.core.scenario.descriptor.configuration.ConfigurationType
import io.qalipsis.core.scenario.descriptor.loader.ScenarioDocument
import io.qalipsis.core.scenario.descriptor.schema.PropertySchemas.Companion.ADDITIONAL_PROPERTIES
import io.qalipsis.core.scenario.descriptor.schema.PropertySchemas.Companion.CHAIN
import io.qalipsis.core.scenario.descriptor.schema.PropertySchemas.Companion.DEFS
import io.qalipsis.core.scenario.descriptor.schema.PropertySchemas.Companion.DESCRIPTION
import io.qalipsis.core.scenario.descriptor.schema.PropertySchemas.Companion.ENUM
import io.qalipsis.core.scenario.descriptor.schema.PropertySchemas.Companion.OBJECT
import io.qalipsis.core.scenario.descriptor.schema.PropertySchemas.Companion.ONE_OF
import io.qalipsis.core.scenario.descriptor.schema.PropertySchemas.Companion.PROPERTIES
import io.qalipsis.core.scenario.descriptor.schema.PropertySchemas.Companion.REQUIRED
import io.qalipsis.core.scenario.descriptor.schema.PropertySchemas.Companion.TEMPLATE
import io.qalipsis.core.scenario.descriptor.schema.PropertySchemas.Companion.TEMPLATE_DEFINITION
import io.qalipsis.core.scenario.descriptor.schema.PropertySchemas.Companion.TYPE
import io.qalipsis.core.scenario.descriptor.schema.PropertySchemas.Companion.anyOf
import io.qalipsis.core.scenario.descriptor.schema.PropertySchemas.Companion.arrayOf
import io.qalipsis.core.scenario.descriptor.schema.PropertySchemas.Companion.ref
import jakarta.inject.Singleton

/**
 * Generates the JSON Schema (draft 2020-12) of the declarative scenario documents of the supported format version, from
 * the declarations of the properties of all the binders available in the process: core steps and steps of the plugins.
 *
 * The schema only describes the structure of the documents: neither the values of the configuration nor the secrets
 * are read.
 */
@Singleton
internal class ScenarioSchemaGenerator(
    stepBinders: Collection<StepBinder>,
    defaultsBinders: Collection<ScenarioDefaultsBinder>,
    expressionEngines: Collection<ExpressionEngine>
) : ScenarioSchemaProvider {

    private val stepBinders = stepBinders.sortedBy { it.type }

    private val defaultsBinders = defaultsBinders.sortedBy { it.namespace }

    private val languages = expressionEngines.map { it.language }.sorted()

    override fun schema(): String = ObjectMapper().writerWithDefaultPrettyPrinter().writeValueAsString(generate())

    fun generate(): Schema {
        val schemas = PropertySchemas(overrides() + commonOptionsReferences())
        return linkedMapOf<String, Any>(
            "\$schema" to "https://json-schema.org/draft/2020-12/schema",
            "title" to "QALIPSIS scenario",
            DESCRIPTION to "Declarative scenario of QALIPSIS, format version ${ScenarioDocument.SUPPORTED_FORMAT}"
        ) + schemas.objectOf(ScenarioDocument.DECLARATION) + (DEFS to definitions(schemas) + commonOptionsDefinitions())
    }

    /**
     * Schemas of the properties whose declaration is too loose to describe them: types and options known only by
     * their binding, and chains of steps whose first step has to be able to start a chain.
     */
    private fun overrides(): Map<PropertyDeclaration, PropertySchemas.() -> Schema> {
        val scenario = ScenarioDocument.DECLARATION["scenario"].properties!!
        return mapOf(
            ScenarioDocument.DECLARATION[ScenarioDocument.FORMAT_VERSION] to { mapOf("const" to ScenarioDocument.SUPPORTED_FORMAT) },
            ScenarioDocument.DECLARATION["expressionLanguage"] to { mapOf(ENUM to languages) },
            ScenarioDocument.DECLARATION["load"] to { ref(ROOT_CHAIN) },
            ScenarioDocument.DECLARATION["background"] to { arrayOf(anyOf(listOf(ref(ROOT_STEP), ref(ROOT_CHAIN)))) },
            scenario["retry"] to { ref(RETRY_POLICY) },
            scenario["profile"] to { ref(EXECUTION_PROFILE) },
            scenario[ScenarioDocument.CONFIGURATION] to {
                mapOf(TYPE to OBJECT, ADDITIONAL_PROPERTIES to normalizableOf(ConfigurationDeclaration.DECLARATION))
            },
            scenario["defaults"] to { defaults() },
            ConfigurationDeclaration.DECLARATION[ConfigurationDeclaration.TYPE] to {
                mapOf(ENUM to ConfigurationType.values().map { it.key })
            },
            CommonStepProperties.DECLARATION[CommonStepProperties.RETRY] to { ref(RETRY_POLICY) }
        )
    }

    /**
     * The common options of the steps are defined once and referenced by all the steps.
     */
    private fun commonOptionsReferences(): Map<PropertyDeclaration, PropertySchemas.() -> Schema> =
        CommonStepProperties.DECLARATION.properties.associateWith { property -> { ref(commonOption(property)) } }

    private fun commonOptionsDefinitions(): Schema = PropertySchemas(overrides()).let { schemas ->
        CommonStepProperties.DECLARATION.properties.associate { commonOption(it) to schemas.of(it) }
    }

    private fun definitions(schemas: PropertySchemas): Schema = linkedMapOf<String, Any>(
        TEMPLATE to TEMPLATE_DEFINITION,
        RETRY_POLICY to schemas.alternatives(
            mapOf("none" to PropertiesDeclaration.NONE, "backoff" to CommonStepProperties.BACKOFF_DECLARATION)
        ),
        EXECUTION_PROFILE to schemas.alternatives(ExecutionProfileBinding.values().associate { it.key to it.properties }),
        CHAIN to nonEmptyArray(ref(STEP)),
        ROOT_CHAIN to nonEmptyArray(ref(NEXT_STEP)) + ("prefixItems" to listOf(ref(ROOT_STEP))),
        BRANCH to anyOf(listOf(ref(NEXT_STEP), nonEmptyArray(ref(NEXT_STEP)))),
        STEP to stepOf(stepBinders),
        ROOT_STEP to stepOf(stepBinders.filter { it.placement.root }),
        NEXT_STEP to stepOf(stepBinders.filter { it.placement.next })
    ) + stepBinders.associate { optionsOf(it) to schemas.normalizableOf(propertiesOf(it)) }

    /**
     * Item of a chain: an object with the key of exactly one of the [binders], and optionally the branches of `split`.
     */
    private fun stepOf(binders: List<StepBinder>): Schema = mapOf(
        TYPE to OBJECT,
        PROPERTIES to binders.associate { it.type to ref(optionsOf(it)) } +
                (ScenarioBindingContext.SPLIT to arrayOf(ref(BRANCH)) + (DESCRIPTION to "Branches starting after the step")),
        ADDITIONAL_PROPERTIES to false,
        ONE_OF to binders.map { mapOf(REQUIRED to listOf(it.type)) }
    )

    /**
     * Properties of the step: the ones of its binder, plus the common ones that the binder does not declare itself.
     */
    private fun propertiesOf(binder: StepBinder): PropertiesDeclaration =
        binder.properties + PropertiesDeclaration(CommonStepProperties.DECLARATION.properties.filter { it.name !in binder.properties })

    /**
     * Default configuration of the plugins, by namespace.
     */
    private fun PropertySchemas.defaults(): Schema = mapOf(
        TYPE to OBJECT,
        PROPERTIES to defaultsBinders.associate { it.namespace to normalizableOf(it.properties) },
        ADDITIONAL_PROPERTIES to false
    )

    /**
     * Value written as `type` or `{ type: { options } }`, such as the retry policy and the execution profile.
     * Only the types without required option can be written alone.
     */
    private fun PropertySchemas.alternatives(types: Map<String, PropertiesDeclaration>): Schema = anyOf(
        listOf(
            mapOf(ENUM to types.filterValues { declaration -> declaration.properties.none { it.required } }.keys.toList()),
            mapOf(
                TYPE to OBJECT,
                PROPERTIES to types.mapValues { (_, declaration) -> normalizableOf(declaration) },
                ADDITIONAL_PROPERTIES to false,
                "minProperties" to 1,
                "maxProperties" to 1
            )
        )
    )

    private fun nonEmptyArray(items: Schema): Schema = arrayOf(items) + ("minItems" to 1)

    private fun optionsOf(binder: StepBinder) = "options.${binder.type}"

    private fun commonOption(property: PropertyDeclaration) = "common.${property.name}"

    private operator fun PropertiesDeclaration.get(name: String): PropertyDeclaration = properties.first { it.name == name }

    private companion object {

        const val STEP = "step"

        const val ROOT_STEP = "rootStep"

        const val NEXT_STEP = "nextStep"

        /**
         * Chain whose first step can start a chain.
         */
        const val ROOT_CHAIN = "rootChain"

        /**
         * Branch of `split`: a step or a chain, whose steps follow another one.
         */
        const val BRANCH = "branch"

        const val RETRY_POLICY = "retryPolicy"

        const val EXECUTION_PROFILE = "executionProfile"
    }
}
