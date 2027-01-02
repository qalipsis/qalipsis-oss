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

import io.micronaut.core.beans.BeanIntrospector
import io.micronaut.core.type.Argument
import io.qalipsis.api.scenario.descriptor.AliasCategory
import io.qalipsis.api.scenario.descriptor.AliasProvider
import io.qalipsis.api.scenario.descriptor.BindingContext
import io.qalipsis.api.scenario.descriptor.CommonStepProperties
import io.qalipsis.api.scenario.descriptor.DescriptorException
import io.qalipsis.api.scenario.descriptor.DescriptorNode
import io.qalipsis.api.scenario.descriptor.ListNode
import io.qalipsis.api.scenario.descriptor.ObjectNode
import io.qalipsis.api.scenario.descriptor.PropertiesDeclaration
import io.qalipsis.api.scenario.descriptor.SourceLocation
import io.qalipsis.api.scenario.descriptor.StepAnchor
import io.qalipsis.api.scenario.descriptor.StepBinder
import io.qalipsis.api.scenario.descriptor.expression.Expression
import io.qalipsis.api.scenario.descriptor.value
import io.qalipsis.api.steps.StageStepEndSpecification
import io.qalipsis.api.steps.StepMonitoringConfiguration
import io.qalipsis.api.steps.StepSpecification
import java.util.Collections
import java.util.IdentityHashMap
import jakarta.validation.Validator

/**
 * [BindingContext] of a single scenario.
 */
internal class ScenarioBindingContext(
    private val converter: NodeConverter,
    private val stepBinders: Map<String, StepBinder>,
    private val aliasProviders: Collection<AliasProvider<*>>,
    private val validator: Validator
) : BindingContext {

    /**
     * Location of each created step in the document, by identity since two specifications may be equal.
     */
    private val stepLocations = IdentityHashMap<StepSpecification<*, *, *>, SourceLocation>()

    private val mutableStepTypes = sortedSetOf<String>()

    /**
     * Types of the steps bound so far.
     */
    val stepTypes: Set<String>
        get() = mutableStepTypes

    /**
     * Steps having a name in the document, to detect the duplicates and to find the referenced ones.
     */
    private val namedSteps = mutableMapOf<String, NamedStep>()

    /**
     * References to other steps, to verify once all the steps are created.
     */
    private val references = mutableListOf<StepReference>()

    /**
     * Nodes of the references made by the step being bound, until its specification is created.
     */
    private var currentReferences = mutableListOf<DescriptorNode>()

    override fun <T : Any> value(node: DescriptorNode, type: Class<T>): T = converter.value(node, Argument.of(type))

    override fun expression(node: DescriptorNode, variables: Set<String>): Expression<Any?> =
        converter.expression(node, variables)

    override fun template(node: DescriptorNode, variables: Set<String>): Expression<Any?> =
        converter.template(node, variables)

    @Suppress("UNCHECKED_CAST")
    override fun <T : Any> alias(category: AliasCategory<T>, node: DescriptorNode): T {
        val aliases = aliasProviders.filter { it.category == category }.flatMap { it.aliases.entries }
        val name = node.asScalar().text
        return aliases.firstOrNull { it.key.equals(name, ignoreCase = true) }?.value as T?
            ?: throw node.error("The ${category.name} '$name' is unknown, expected: ${aliases.joinToString { it.key }}")
    }

    override fun bindBean(bean: Any, node: ObjectNode) {
        converter.bindBean(bean, node)
    }

    override fun bindMonitoring(configuration: StepMonitoringConfiguration, node: DescriptorNode) {
        val options = node.asObject()
        value<Boolean>(options, "events")?.let { configuration.events = it }
        value<Boolean>(options, "meters")?.let { configuration.meters = it }
    }

    override fun stepReference(node: DescriptorNode): String = value<String>(node).also { currentReferences += node }

    override fun bindSteps(anchor: StepAnchor, node: DescriptorNode): StepSpecification<*, *, *> {
        // A chain of a single step can be written without list.
        val steps = (node as? ListNode)?.items ?: listOf(node)
        if (steps.isEmpty()) throw node.error("At least one step is expected")
        // Each step is added to the previous one; the last created step is returned, so that the caller can go on
        // with the chain. The list is not empty, so the final anchor is always a Next.
        return steps.fold(anchor) { previous, step -> StepAnchor.Next(bindStep(previous, step.asObject())) }
            .let { (it as StepAnchor.Next).previous }
    }

    /**
     * Binds one item of a chain and returns the created step. An item is an object with exactly one step,
     * keyed by its type, and an optional `split`:
     *
     * ```yaml
     * - http:                   # type of the step, selecting its StepBinder
     *     url: /orders          # option of the step itself, given to the binder
     *     name: get-orders      # common option, applied after the step is created
     *     timeout: PT5S         # common option
     *   split:                  # optional branches, each one a chain receiving the output of the step
     *     - verify: { ... }     # a branch of a single step
     *     - - map: { ... }      # a branch of several steps
     *       - log: { ... }
     * ```
     *
     * Steps:
     * 1. the step type is resolved to its [StepBinder] and its place in the chain verified;
     * 2. the short forms are expanded (`delay: 1s` into `delay: { duration: 1s }`);
     * 3. the options are split between the ones of the binder and the common ones ([CommonStepProperties]),
     *    an option declared by both being given to the binder; each set is validated;
     * 4. the binder creates the step and adds it to [anchor];
     * 5. the common options are applied and the branches of `split` bound.
     *
     * The errors thrown by the binder or the DSL are located on the type of the step in the document.
     */
    private fun bindStep(anchor: StepAnchor, item: ObjectNode): StepSpecification<*, *, *> {
        val (split, steps) = item.partition { it == SPLIT }
        val (type, content) = steps.fields.entries.singleOrNull()
            ?: throw item.error("Exactly one step is expected, but found: ${steps.fields.keys.joinToString().ifEmpty { "none" }}")
        val step = item.locationOf(type)
        val binder = stepBinders[type]
            ?: throw item.errorOn(type, "The step '$type' is unknown, expected: ${stepBinders.keys.sorted().joinToString()}")
        verifyPlacement(binder, anchor, item)
        mutableStepTypes += type

        // The options of a step can be written in a short form.
        val node = binder.properties.normalize(content)
        val (common, own) = node.partition { it !in binder.properties && it in CommonStepProperties.DECLARATION }
        CommonStepProperties.DECLARATION.validate(common)
        validateOwnProperties(binder, own)

        val specification = locateErrors(step) { createSpecification(binder, anchor, own) }
        record(specification, step)
        locateErrors(step) { CommonOptionsBinding.bind(specification, common, this) }
        // Some steps, such as the meters, declare the name as one of their own properties.
        node[CommonStepProperties.NAME]?.let { registerName(it, specification) }
        verifyNoDisplayedSecret(CommonStepProperties.DECLARATION, common)
        verifyNoDisplayedSecret(binder.properties, own)
        split[SPLIT]?.let { bindBranches(specification, it) }
        return specification
    }

    /**
     * Calls the binder and links the references it makes to the created step. A binder can itself bind other steps,
     * which have their own references.
     */
    private fun createSpecification(binder: StepBinder, anchor: StepAnchor, node: ObjectNode): StepSpecification<*, *, *> {
        val parentReferences = currentReferences
        currentReferences = mutableListOf()
        return binder.bind(anchor, node, this).also { specification ->
            currentReferences.mapTo(references) { StepReference(it, specification) }
            currentReferences = parentReferences
        }
    }

    /**
     * Verifies that the step can be at its place in the chain: some steps can only start a chain, such as a poll of
     * a database, others can only follow another step, such as a verification.
     */
    private fun verifyPlacement(binder: StepBinder, anchor: StepAnchor, item: ObjectNode) {
        if (anchor is StepAnchor.Root && !binder.placement.root) {
            throw item.errorOn(binder.type, "The step '${binder.type}' cannot be the first one of a chain")
        }
        if (anchor is StepAnchor.Next && !binder.placement.next) {
            throw item.errorOn(binder.type, "The step '${binder.type}' can only be the first one of a chain")
        }
    }

    /**
     * Fails on the first property unknown by the step, listing the accepted ones, then validates the values of the known ones.
     */
    private fun validateOwnProperties(binder: StepBinder, node: ObjectNode) {
        node.fields.keys.firstOrNull { it !in binder.properties }?.let { unknown ->
            val expected = (binder.properties.properties + CommonStepProperties.DECLARATION.properties).map { it.name }.distinct()
            throw node.errorOn(
                unknown, "The property '$unknown' is unknown for the step '${binder.type}', expected: ${expected.joinToString()}"
            )
        }
        binder.properties.validate(node)
    }

    /**
     * Keeps the name of the step, and fails when it was already given to another step of the scenario, mentioning the
     * location of the first one.
     */
    private fun registerName(node: DescriptorNode, specification: StepSpecification<*, *, *>) {
        namedSteps.put(value(node), NamedStep(specification, node.location))?.let { previous ->
            throw node.error("The step name '${node.asScalar().text}' is already used at ${previous.location}")
        }
    }

    /**
     * Fails when a property shown to the users, such as a name or a message, contains a secret.
     *
     * It has to be called after the properties were bound, since the secrets are detected when compiling the expressions.
     */
    private fun verifyNoDisplayedSecret(declaration: PropertiesDeclaration, node: ObjectNode) {
        declaration.properties.forEach { property ->
            val value = node[property.name] ?: return@forEach
            if (property.display) {
                converter.findSecret(value)?.let { throw it.error("A secret cannot be used in '${property.name}', which is displayed") }
            }
            property.properties?.let { nested ->
                val items = if (value is ListNode) value.items else listOf(value)
                items.filterIsInstance<ObjectNode>().forEach { verifyNoDisplayedSecret(nested, it) }
            }
        }
    }

    /**
     * Binds each item of `split` as a chain receiving the output of [specification].
     */
    @Suppress("UNCHECKED_CAST")
    private fun bindBranches(specification: StepSpecification<*, *, *>, branches: DescriptorNode) {
        (specification as StepSpecification<Any?, Any?, *>).split {
            branches.asList().items.forEach { branch -> bindSteps(StepAnchor.Next(this), branch) }
        }
    }

    /**
     * Keeps the location of the step, to report the violations detected by [verify] where the step is written.
     *
     * A stage is created as a pair of specifications, the start and the end: the location is recorded for both,
     * the binder returns the end, while the common options, such as the name, are applied to the start, whose
     * violations have to be located too.
     */
    private fun record(specification: StepSpecification<*, *, *>, location: SourceLocation) {
        stepLocations[specification] = location
        // The options of a stage are applied to its start.
        (specification as? StageStepEndSpecification<*, *>)?.let { stepLocations[it.start] = location }
    }

    /**
     * Verifies the scenario once all its steps are created: the references between the steps, then the same constraints
     * as at the conversion of the steps, but with the location of the faulty one.
     */
    fun verify() {
        verifyReferences()
        stepLocations.forEach { (specification, location) ->
            if (BeanIntrospector.SHARED.findIntrospection(specification.javaClass).isPresent) {
                validator.validate(specification).takeIf { it.isNotEmpty() }?.let { violations ->
                    throw DescriptorException(
                        location, violations.joinToString("; ") { "${it.propertyPath}: ${it.message}" }
                    )
                }
            }
        }
    }

    /**
     * Fails when a referenced step does not exist, or waits itself for the step which refers to it: the creation of the
     * steps would never end.
     */
    private fun verifyReferences() {
        val dependents = IdentityHashMap<StepSpecification<*, *, *>, MutableList<StepSpecification<*, *, *>>>()
        references.forEach { (node, specification) ->
            val referenced = namedSteps[value(node)]?.specification
                ?: throw node.error("The step '${node.asScalar().text}' does not exist in the scenario")
            dependents.computeIfAbsent(referenced) { mutableListOf() } += specification
        }
        references.forEach { (node, specification) ->
            if (isAfter(namedSteps.getValue(value(node)).specification, specification, dependents)) {
                throw node.error("The step '${node.asScalar().text}' cannot be used here, because it is executed after this step")
            }
        }
    }

    /**
     * Returns `true` when [step] is [first] or is created after it, following the chains and the references.
     */
    private fun isAfter(
        step: StepSpecification<*, *, *>, first: StepSpecification<*, *, *>,
        dependents: Map<StepSpecification<*, *, *>, List<StepSpecification<*, *, *>>>
    ): Boolean {
        val visited = Collections.newSetFromMap(IdentityHashMap<StepSpecification<*, *, *>, Boolean>())
        val pending = ArrayDeque(listOf(first))
        while (pending.isNotEmpty()) {
            val current = pending.removeFirst()
            if (current === step) return true
            if (visited.add(current)) pending += current.nextSteps + dependents[current].orEmpty()
        }
        return false
    }

    private class NamedStep(val specification: StepSpecification<*, *, *>, val location: SourceLocation)

    /**
     * Use of a step by its name, set in [node], by the step [specification].
     */
    private data class StepReference(val node: DescriptorNode, val specification: StepSpecification<*, *, *>)

    companion object {
        const val SPLIT = "split"
    }
}
