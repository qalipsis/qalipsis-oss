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

import kotlin.reflect.KClass

/**
 * Nature of the content of a property.
 */
enum class PropertyKind {

    /**
     * Value known when the scenario is loaded: a literal, or a template without any reference to runtime data.
     */
    VALUE,

    /**
     * Raw expression, evaluated at runtime.
     */
    EXPRESSION,

    /**
     * One raw expression, or a list of them.
     */
    EXPRESSIONS,

    /**
     * Value, or tree of values, whose strings may contain `{{ ... }}` placeholders evaluated at runtime.
     */
    TEMPLATE,

    /**
     * Object having its own declared properties.
     */
    OBJECT,

    /**
     * List of values, or of objects when the items have declared properties. The objects can be written in short form,
     * and a single one without list, when their declaration has a shorthand.
     */
    LIST,

    /**
     * Object with free names of fields.
     */
    MAP,

    /**
     * Chain of steps.
     */
    STEPS,

    /**
     * Step providing additional data: the name of a step of the scenario, or an object with the key
     * [PropertiesDeclaration.SOURCE_STEPS] for a chain of steps only used for this purpose.
     */
    STEP_SOURCE,

    /**
     * Content only known by the binder.
     */
    ANY
}

/**
 * Declaration of a property of a step or of a nested object.
 *
 * @property name key in the document
 * @property description text for the users, in the documentation and the JSON Schema
 * @property type type of a [PropertyKind.VALUE], or of the items of a [PropertyKind.LIST]
 * @property required whether the property has to be set
 * @property shorthand whether the property receives the value set directly on the step, as in `delay: 1s`
 * @property properties declared properties of an [PropertyKind.OBJECT] or of the items of a [PropertyKind.LIST]
 * @property display whether the value is shown in the reports, logs or events: the secrets are refused in it
 */
data class PropertyDeclaration(
    val name: String,
    val kind: PropertyKind,
    val description: String,
    val type: KClass<*> = String::class,
    val required: Boolean = false,
    val shorthand: Boolean = false,
    val properties: PropertiesDeclaration? = null,
    val display: Boolean = false
)

/**
 * Properties accepted by a node. The same declaration is used to validate the documents and to describe their format.
 */
class PropertiesDeclaration(val properties: List<PropertyDeclaration>) {

    private val byName = properties.associateBy { it.name }

    private val shorthand = properties.singleOrNull { it.shorthand }

    init {
        require(byName.size == properties.size) { "The properties ${properties.map { it.name }} are not unique" }
        require(properties.count { it.shorthand } <= 1) { "Only one property can be the shorthand" }
    }

    operator fun contains(name: String) = name in byName

    /**
     * Converts the short forms into an object: `delay: 1s` into `delay: { duration: 1s }`, and `pipe:` into `pipe: {}`.
     */
    fun normalize(node: DescriptorNode): ObjectNode = when {
        node is ObjectNode -> node
        node is ScalarNode && node.value == null -> ObjectNode(emptyMap(), node.location)
        shorthand != null -> ObjectNode(mapOf(shorthand.name to node), node.location)
        else -> node.asObject()
    }

    /**
     * Returns the objects of a list, after the conversion of the short forms. For example, all these lists are equivalent
     * when `expression` is the shorthand:
     *
     * ```yaml
     * that: input > 1
     * that: [ input > 1 ]
     * that: [ { expression: input > 1 } ]
     * ```
     */
    fun itemsOf(node: DescriptorNode): List<ObjectNode> =
        (if (node is ListNode || shorthand == null) node.asList().items else listOf(node)).map(::normalize)

    /**
     * Verifies the names and the structure of the fields. The values are verified when they are bound.
     *
     * @throws DescriptorException for the first error
     */
    fun validate(node: ObjectNode) {
        node.fields.forEach { (name, field) ->
            val property = byName[name] ?: throw node.errorOn(
                name,
                "The property '$name' is unknown, " +
                        if (byName.isEmpty()) "none is expected" else "expected: ${byName.keys.joinToString()}"
            )
            validate(property, field)
        }
        properties.firstOrNull { it.required && it.name !in node.fields }?.let { node.required(it.name) }
    }

    /**
     * Verifies that the node has the shape expected for the kind of property, and the nested properties when they are declared.
     * The values themselves are verified later, when they are converted by the binder.
     */
    private fun validate(property: PropertyDeclaration, field: DescriptorNode) {
        when (property.kind) {
            PropertyKind.VALUE, PropertyKind.EXPRESSION -> field.asScalar()
            PropertyKind.MAP -> field.asObject()
            PropertyKind.OBJECT -> property.properties?.let { it.validate(it.normalize(field)) } ?: field.asObject()
            PropertyKind.EXPRESSIONS -> if (field is ListNode) field.items.forEach { it.asScalar() } else field.asScalar()
            PropertyKind.LIST -> property.properties?.let { it.itemsOf(field).forEach(it::validate) } ?: field.asList()
            PropertyKind.STEPS -> field.asList()
            PropertyKind.STEP_SOURCE -> if (field !is ScalarNode) SOURCE.validate(field.asObject())
            PropertyKind.TEMPLATE, PropertyKind.ANY -> Unit
        }
    }

    operator fun plus(other: PropertiesDeclaration) = PropertiesDeclaration(properties + other.properties)

    companion object {

        val NONE = PropertiesDeclaration(emptyList())

        /**
         * Key of the chain of steps in a [PropertyKind.STEP_SOURCE].
         */
        const val SOURCE_STEPS = "steps"

        private val SOURCE = properties { steps(SOURCE_STEPS, "Steps providing the data, the output of the last one", required = true) }
    }
}

/**
 * Declares the properties of a node.
 */
fun properties(declaration: PropertiesBuilder.() -> Unit): PropertiesDeclaration =
    PropertiesBuilder().apply(declaration).build()

/**
 * Builder of [PropertiesDeclaration], to be used with the function [properties].
 */
class PropertiesBuilder internal constructor() {

    private val properties = mutableListOf<PropertyDeclaration>()

    fun value(
        name: String, type: KClass<*>, description: String, required: Boolean = false, shorthand: Boolean = false,
        display: Boolean = false
    ) = add(PropertyDeclaration(name, PropertyKind.VALUE, description, type, required, shorthand, display = display))

    fun expression(name: String, description: String, required: Boolean = false, shorthand: Boolean = false) =
        add(PropertyDeclaration(name, PropertyKind.EXPRESSION, description, required = required, shorthand = shorthand))

    fun expressions(name: String, description: String, required: Boolean = false, shorthand: Boolean = false) =
        add(PropertyDeclaration(name, PropertyKind.EXPRESSIONS, description, required = required, shorthand = shorthand))

    fun template(
        name: String, description: String, required: Boolean = false, shorthand: Boolean = false, display: Boolean = false
    ) = add(
        PropertyDeclaration(
            name, PropertyKind.TEMPLATE, description, required = required, shorthand = shorthand, display = display
        )
    )

    fun obj(name: String, description: String, required: Boolean = false, declaration: PropertiesBuilder.() -> Unit) =
        obj(name, description, properties(declaration), required)

    /**
     * Object whose properties are declared apart, for example because they are shared with other properties.
     */
    fun obj(name: String, description: String, properties: PropertiesDeclaration, required: Boolean = false) =
        add(PropertyDeclaration(name, PropertyKind.OBJECT, description, required = required, properties = properties))

    /**
     * List of single values.
     */
    fun values(name: String, type: KClass<*>, description: String, required: Boolean = false, shorthand: Boolean = false) =
        add(PropertyDeclaration(name, PropertyKind.LIST, description, type, required, shorthand))

    /**
     * List of objects.
     */
    fun objects(name: String, description: String, required: Boolean = false, declaration: PropertiesBuilder.() -> Unit) =
        objects(name, description, properties(declaration), required)

    /**
     * List of objects, whose properties are declared apart, for example because the binder uses
     * [PropertiesDeclaration.itemsOf] to read them.
     */
    fun objects(
        name: String, description: String, items: PropertiesDeclaration, required: Boolean = false, shorthand: Boolean = false
    ) = add(PropertyDeclaration(name, PropertyKind.LIST, description, required = required, shorthand = shorthand, properties = items))

    fun map(name: String, description: String, required: Boolean = false, display: Boolean = false) =
        add(PropertyDeclaration(name, PropertyKind.MAP, description, required = required, display = display))

    fun steps(name: String, description: String, required: Boolean = false, shorthand: Boolean = false) =
        add(PropertyDeclaration(name, PropertyKind.STEPS, description, required = required, shorthand = shorthand))

    /**
     * Step providing additional data, see [PropertyKind.STEP_SOURCE].
     */
    fun stepSource(name: String, description: String, required: Boolean = false) =
        add(PropertyDeclaration(name, PropertyKind.STEP_SOURCE, description, required = required))

    fun any(name: String, description: String, required: Boolean = false, shorthand: Boolean = false) =
        add(PropertyDeclaration(name, PropertyKind.ANY, description, required = required, shorthand = shorthand))

    /**
     * Option `monitoring`, for the steps able to publish events and meters. See [BindingContext.bindMonitoring].
     */
    fun monitoring() = obj(MONITORING, "Monitoring of the step") {
        value("events", Boolean::class, "Publishes the events of the step")
        value("meters", Boolean::class, "Publishes the meters of the step")
    }

    /**
     * Appends the property. The order of the declaration is the one of the properties in the error messages.
     */
    private fun add(property: PropertyDeclaration) {
        properties += property
    }

    internal fun build() = PropertiesDeclaration(properties.toList())

    companion object {

        const val MONITORING = "monitoring"
    }
}
