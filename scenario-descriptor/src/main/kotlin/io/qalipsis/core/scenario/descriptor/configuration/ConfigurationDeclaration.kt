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

package io.qalipsis.core.scenario.descriptor.configuration

import io.qalipsis.api.scenario.ScenarioParameter
import io.qalipsis.api.scenario.descriptor.DescriptorNode
import io.qalipsis.api.scenario.descriptor.ObjectNode
import io.qalipsis.api.scenario.descriptor.ScalarNode
import io.qalipsis.api.scenario.descriptor.SourceLocation
import io.qalipsis.api.scenario.descriptor.properties
import io.qalipsis.core.scenario.descriptor.expression.cel.duration

/**
 * Types of the declared configuration properties.
 *
 * @property parse converts the text, throwing an [IllegalArgumentException] when it is not valid
 */
internal enum class ConfigurationType(val key: String, val parse: (String) -> Any) {
    STRING("string", { it }),
    INTEGER("integer", { it.trim().toLong() }),
    DECIMAL("decimal", { it.trim().toDouble() }),
    BOOLEAN("boolean", { it.trim().lowercase().toBooleanStrict() }),
    DURATION("duration", ::duration);
}

/**
 * Property or secret expected by a scenario, declared in `scenario.configuration`:
 *
 * ```yaml
 * configuration:
 *   target.url: http://localhost:8080                   # short form, with only the default value
 *   load.minions: { type: integer, default: 100 }
 *   shop.region: { description: "Region of the shop" }  # without default: has to be set
 *   shop.api-token: { secret: true }
 * ```
 *
 * @property default default value, already converted into the type
 * @property defaultText default value as written in the document
 */
internal class ConfigurationDeclaration(
    val key: String,
    val type: ConfigurationType,
    val default: Any?,
    val isSecret: Boolean,
    val location: SourceLocation,
    val defaultText: String? = null,
    val description: String? = null
) {

    /**
     * Describes the declaration as a parameter of the scenario. A secret or a property without default is required.
     */
    fun toParameter() = ScenarioParameter(
        key = key,
        type = type.key,
        required = isSecret || default == null,
        defaultValue = defaultText,
        description = description,
        secret = isSecret
    )

    companion object {

        const val TYPE = "type"
        private const val DEFAULT = "default"
        private const val DESCRIPTION = "description"
        private const val SECRET = "secret"

        val DECLARATION = properties {
            value(TYPE, String::class, "Type of the value, defaults to string")
            value(DEFAULT, String::class, "Value used when the property is not set", shorthand = true)
            value(DESCRIPTION, String::class, "Purpose of the property")
            value(SECRET, Boolean::class, "Whether the value is a secret, defaults to false")
        }

        /**
         * Reads all the declarations of a scenario, by key.
         */
        fun parse(node: ObjectNode?): Map<String, ConfigurationDeclaration> = node?.fields.orEmpty()
            .mapValues { (key, value) -> parse(key, node!!.locationOf(key), value) }

        /**
         * Reads the declaration of a single property, either the default value only or an object with the options.
         * The default value is verified against the type, to fail when the scenario is loaded.
         */
        private fun parse(key: String, location: SourceLocation, node: DescriptorNode): ConfigurationDeclaration {
            val options = DECLARATION.normalize(node).also(DECLARATION::validate)
            val isSecret = options[SECRET]?.asScalar()?.let {
                it.value as? Boolean ?: throw it.error("The value '${it.text}' is not a valid Boolean")
            } ?: false
            if (isSecret) {
                // A default secret would be written in clear in the scenario.
                listOf(DEFAULT, TYPE).firstOrNull { it in options.fields }?.let {
                    throw options.errorOn(it, "The property '$it' is not supported for a secret")
                }
            }
            val type = options[TYPE]?.asScalar()?.let(::type) ?: ConfigurationType.STRING
            val defaultNode = options[DEFAULT]?.asScalar()?.takeIf { it.value != null }
            val default = defaultNode?.let { value ->
                convert(type, value.text) ?: throw value.error("The value '${value.text}' is not a valid ${type.key}")
            }
            val description = options[DESCRIPTION]?.asScalar()?.text
            return ConfigurationDeclaration(key, type, default, isSecret, location, defaultNode?.text, description)
        }

        /**
         * Returns the type having the name written in the file, such as `integer`.
         */
        private fun type(node: ScalarNode): ConfigurationType =
            ConfigurationType.values().firstOrNull { it.key.equals(node.text, ignoreCase = true) } ?: throw node.error(
                "The type '${node.text}' is unknown, expected: ${ConfigurationType.values().joinToString { it.key }}"
            )

        /**
         * Converts the text, or returns `null` when it is not valid.
         */
        fun convert(type: ConfigurationType, text: String): Any? = try {
            type.parse(text)
        } catch (e: RuntimeException) {
            null
        }
    }
}
