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

import io.qalipsis.api.scenario.descriptor.PropertiesDeclaration
import io.qalipsis.api.scenario.descriptor.PropertyDeclaration
import io.qalipsis.api.scenario.descriptor.PropertyKind
import java.math.BigInteger
import java.time.Duration
import kotlin.reflect.KClass

/**
 * Part of a JSON Schema.
 */
internal typealias Schema = Map<String, Any>

/**
 * Converts the declarations of properties into JSON Schema (draft 2020-12), with the same tolerance as the
 * validation of the documents: short forms, templates in typed values, case-insensitive enumerations.
 *
 * @property overrides schemas replacing the generated ones, for the properties whose declaration is too loose to
 * describe them, such as the retry policy declared as [PropertyKind.ANY]
 */
internal class PropertySchemas(private val overrides: Map<PropertyDeclaration, PropertySchemas.() -> Schema> = emptyMap()) {

    /**
     * Object having only the declared properties.
     */
    fun objectOf(declaration: PropertiesDeclaration): Schema = buildMap {
        put(TYPE, OBJECT)
        put(PROPERTIES, declaration.properties.associate { it.name to of(it) })
        declaration.properties.filter { it.required }.map { it.name }.takeIf { it.isNotEmpty() }?.let { put(REQUIRED, it) }
        put(ADDITIONAL_PROPERTIES, false)
    }

    /**
     * Object written in any of the forms accepted by [PropertiesDeclaration.normalize]: the object itself,
     * the value of its shorthand, or nothing when no property is required.
     */
    fun normalizableOf(declaration: PropertiesDeclaration): Schema {
        val forms = mutableListOf(objectOf(declaration))
        declaration.properties.singleOrNull { it.shorthand }?.let { forms += mapOf(ALL_OF to listOf(of(it), NOT_OBJECT)) }
        if (declaration.properties.none { it.required }) forms += NULL
        return forms.singleOrNull() ?: anyOf(forms)
    }

    fun of(property: PropertyDeclaration): Schema =
        (overrides[property]?.invoke(this) ?: byKind(property)) + (DESCRIPTION to describe(property))

    private fun byKind(property: PropertyDeclaration): Schema = when (property.kind) {
        PropertyKind.VALUE -> valueOf(property.type)
        PropertyKind.EXPRESSION -> SCALAR
        PropertyKind.EXPRESSIONS -> anyOf(listOf(SCALAR, arrayOf(SCALAR)))
        PropertyKind.TEMPLATE, PropertyKind.ANY -> emptyMap()
        PropertyKind.OBJECT -> property.properties?.let(::normalizableOf) ?: objectOf(PropertiesDeclaration.NONE)
        PropertyKind.LIST -> listSchemaOf(property)
        PropertyKind.MAP -> mapOf(TYPE to OBJECT)
        PropertyKind.STEPS -> ref(CHAIN)
        PropertyKind.STEP_SOURCE -> anyOf(listOf(mapOf(TYPE to STRING), stepSource()))
    }

    /**
     * List of values, or of objects read by [PropertiesDeclaration.itemsOf]: a single object can be written without list
     * when the declaration of the items has a shorthand.
     */
    private fun listSchemaOf(property: PropertyDeclaration): Schema {
        val items = property.properties ?: return arrayOf(valueOf(property.type))
        val item = normalizableOf(items)
        return if (items.properties.any { it.shorthand }) anyOf(listOf(arrayOf(item), item)) else arrayOf(item)
    }

    private fun stepSource(): Schema = mapOf(
        TYPE to OBJECT,
        PROPERTIES to mapOf(PropertiesDeclaration.SOURCE_STEPS to ref(CHAIN)),
        REQUIRED to listOf(PropertiesDeclaration.SOURCE_STEPS),
        ADDITIONAL_PROPERTIES to false
    )

    /**
     * Describes a value known when the scenario is loaded: a literal, or a template of the configuration.
     */
    private fun valueOf(type: KClass<*>): Schema = when {
        type == String::class -> SCALAR
        type == Boolean::class -> orTemplate(mapOf(TYPE to "boolean"))
        type in INTEGERS -> orTemplate(mapOf(TYPE to "integer"))
        Number::class.java.isAssignableFrom(type.javaObjectType) -> orTemplate(mapOf(TYPE to "number"))
        type == Duration::class -> mapOf(TYPE to STRING)
        type.java.isEnum -> orTemplate(mapOf(ENUM to enumValues(type)))
        else -> SCALAR
    }

    /**
     * Returns the constants of the enumeration, as declared and in lower case, both being accepted.
     */
    private fun enumValues(type: KClass<*>): List<String> =
        type.java.enumConstants.map { (it as Enum<*>).name }.let { it + it.map(String::lowercase) }.distinct()

    /**
     * Completes the description of the property with how its value is written, when it is not a literal.
     */
    private fun describe(property: PropertyDeclaration): String = property.description + when {
        property.kind == PropertyKind.EXPRESSION -> ". Expression evaluated at runtime"
        property.kind == PropertyKind.EXPRESSIONS -> ". Expression evaluated at runtime, or list of expressions"
        property.kind == PropertyKind.TEMPLATE -> ". Value or tree of values, whose texts can contain {{ }} evaluated at runtime"
        property.kind == PropertyKind.VALUE && property.type == Duration::class -> ". Duration such as 500ms, 10s or PT1M"
        else -> ""
    }

    private fun orTemplate(schema: Schema) = anyOf(listOf(schema, ref(TEMPLATE)))

    companion object {

        const val DEFS = "\$defs"
        const val TYPE = "type"
        const val OBJECT = "object"
        const val STRING = "string"
        const val PROPERTIES = "properties"
        const val REQUIRED = "required"
        const val ADDITIONAL_PROPERTIES = "additionalProperties"
        const val DESCRIPTION = "description"
        const val ENUM = "enum"
        const val ALL_OF = "allOf"
        const val ANY_OF = "anyOf"
        const val ONE_OF = "oneOf"

        /**
         * Definition of a chain of steps.
         */
        const val CHAIN = "chain"

        /**
         * Definition of a text containing `{{ }}`.
         */
        const val TEMPLATE = "template"

        /**
         * Any single value: the texts, numbers and booleans are accepted, since a value is written as text in a file
         * when it is not quoted.
         */
        val SCALAR: Schema = mapOf(TYPE to kotlin.collections.listOf(STRING, "number", "boolean"))

        val NULL: Schema = mapOf(TYPE to "null")

        val TEMPLATE_DEFINITION: Schema = mapOf(TYPE to STRING, "pattern" to "\\{\\{[\\s\\S]*\\}\\}")

        private val NOT_OBJECT: Schema = mapOf("not" to mapOf(TYPE to OBJECT))

        private val INTEGERS = setOf(Int::class, Long::class, Short::class, Byte::class, BigInteger::class)

        fun ref(definition: String): Schema = mapOf("\$ref" to "#/$DEFS/$definition")

        fun anyOf(schemas: List<Schema>): Schema = mapOf(ANY_OF to schemas)

        fun arrayOf(items: Schema): Schema = mapOf(TYPE to "array", "items" to items)
    }
}
