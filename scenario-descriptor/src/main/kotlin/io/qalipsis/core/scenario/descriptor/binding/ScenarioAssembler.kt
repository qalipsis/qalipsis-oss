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

package io.qalipsis.core.scenario.descriptor.binding

import io.micronaut.core.convert.ConversionService
import io.qalipsis.api.scenario.ConfigurableScenarioSpecification
import io.qalipsis.api.scenario.ConfiguredScenarioSpecification
import io.qalipsis.api.scenario.Injector
import io.qalipsis.api.scenario.ScenarioSource
import io.qalipsis.api.scenario.ScenarioSpecification
import io.qalipsis.api.scenario.descriptor.AliasProvider
import io.qalipsis.api.scenario.descriptor.BindingContext
import io.qalipsis.api.scenario.descriptor.DescriptorException
import io.qalipsis.api.scenario.descriptor.DescriptorNode
import io.qalipsis.api.scenario.descriptor.ObjectNode
import io.qalipsis.api.scenario.descriptor.ScenarioDefaultsBinder
import io.qalipsis.api.scenario.descriptor.SourceLocation
import io.qalipsis.api.scenario.descriptor.StepAnchor
import io.qalipsis.api.scenario.descriptor.StepBinder
import io.qalipsis.api.scenario.descriptor.atLeast
import io.qalipsis.api.scenario.descriptor.configuration.SecretResolver
import io.qalipsis.api.scenario.descriptor.expression.ExpressionEngine
import io.qalipsis.api.scenario.scenario
import io.qalipsis.core.redaction.SecretRedactor
import io.qalipsis.core.scenario.descriptor.configuration.DeclaredScenarioConfiguration
import io.qalipsis.core.scenario.descriptor.loader.ScenarioDocument
import jakarta.inject.Singleton
import javax.validation.Validator

/**
 * Creates the specification of a scenario from its document, with the same functions as a scenario in Kotlin.
 *
 * The configuration is read with the [Injector] of the factory, like the scenarios in Kotlin: the injector restricts the
 * properties a scenario can read, for example to the ones of its tenant.
 */
@Singleton
internal class ScenarioAssembler(
    stepBinders: Collection<StepBinder>,
    defaultsBinders: Collection<ScenarioDefaultsBinder>,
    private val aliasProviders: Collection<AliasProvider<*>>,
    expressionEngines: Collection<ExpressionEngine>,
    private val conversionService: ConversionService<*>,
    private val validator: Validator,
    private val injector: Injector,
    private val secretResolvers: Collection<SecretResolver>
) {

    private val stepBinders = stepBinders.uniqueBy("binder for the step") { it.type }

    private val defaultsBinders = defaultsBinders.uniqueBy("binder for the defaults of") { it.namespace }

    private val expressionEngines = expressionEngines.uniqueBy("engine for the language") { it.language }

    /**
     * Creates the specification of the scenario of [document], with [overrides] taking precedence over the other sources
     * of configuration.
     */
    fun assemble(document: ScenarioDocument, overrides: Map<String, String> = emptyMap()): ConfiguredScenarioSpecification {
        val configuration = DeclaredScenarioConfiguration(injector, secretResolvers, document.configuration, overrides)
        configuration.verify()
        val converter = NodeConverter(engine(document.expressionLanguage), conversionService, configuration)
        val context = ScenarioBindingContext(converter, stepBinders, aliasProviders, validator)

        val specification = scenario { configure(this, document.scenario, context) }
        (specification as ScenarioSpecification).source = ScenarioSource.FILE
        specification.parameters = document.configuration.values.map { it.toParameter() }
        context.bindSteps(StepAnchor.Root(specification.start()), document.load)
        document.background.forEach { chain ->
            context.bindSteps(StepAnchor.Root(specification as ScenarioSpecification), chain)
        }
        context.verify()
        specification.stepTypes = context.stepTypes.toSet()
        return specification as ConfiguredScenarioSpecification
    }

    /**
     * Returns the expression engine of the language set by the key `expressionLanguage` of the document,
     * CEL when the key is absent.
     */
    private fun engine(node: DescriptorNode?): ExpressionEngine {
        val language = node?.asScalar()?.text ?: DEFAULT_LANGUAGE
        val message = "The expression language '$language' is unknown, expected: ${expressionEngines.keys.joinToString()}"
        return expressionEngines[language] ?: throw node?.error(message) ?: IllegalStateException(message)
    }

    /**
     * Applies the scenario-level configuration of the document: `minionsCount`, `retry`, `profile` and `defaults`.
     *
     * Each entry of `defaults` is applied by the [ScenarioDefaultsBinder] of its namespace,
     * for example `defaults: { http: { ... } }` by the one of the HTTP plugin.
     */
    private fun configure(scenario: ConfigurableScenarioSpecification, node: ObjectNode, context: BindingContext) {
        context.atLeast(node, "minionsCount", 1)?.let { scenario.minionsCount = it }
        node["retry"]?.let { scenario.retryPolicy(context.retryPolicy(it)) }
        node["profile"]?.let { profile -> scenario.profile { ExecutionProfileBinding.bind(this, profile, context) } }
        node["defaults"]?.asObject()?.let { defaults ->
            defaults.fields.forEach { (namespace, values) ->
                val binder = defaultsBinders[namespace]
                    ?: throw defaults.errorOn(namespace, "There is no default configuration for '$namespace'")
                val options = binder.properties.normalize(values).also(binder.properties::validate)
                locateErrors(defaults.locationOf(namespace)) { binder.bind(scenario, options, context) }
            }
        }
    }

    /**
     * Indexes the beans by their key (step type, namespace or language), failing at start-up when two beans
     * share the same key, for example two plugins providing the same step type.
     */
    private fun <T> Collection<T>.uniqueBy(description: String, key: (T) -> String): Map<String, T> =
        groupBy(key).mapValues { (name, candidates) ->
            require(candidates.size == 1) {
                "There are several instances of $description $name: ${candidates.joinToString { it!!::class.java.name }}"
            }
            candidates.single()
        }

    private companion object {
        const val DEFAULT_LANGUAGE = "cel"
    }
}

/**
 * Adds the location to the errors thrown by the DSL and the plugins, which may contain the value of a secret.
 */
internal fun <T> locateErrors(location: SourceLocation, block: () -> T): T = try {
    block()
} catch (e: DescriptorException) {
    throw e
} catch (e: Exception) {
    throw DescriptorException(location, SecretRedactor.redact(e.message ?: e.javaClass.name), SecretRedactor.redact(e))
}
