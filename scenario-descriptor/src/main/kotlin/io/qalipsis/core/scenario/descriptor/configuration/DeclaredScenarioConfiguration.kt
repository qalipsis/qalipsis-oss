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

import io.micronaut.core.value.PropertyResolver
import io.qalipsis.api.scenario.descriptor.DescriptorException
import io.qalipsis.api.scenario.descriptor.configuration.ScenarioConfiguration
import io.qalipsis.api.scenario.descriptor.configuration.Secret
import io.qalipsis.api.scenario.descriptor.configuration.SecretResolver
import io.qalipsis.core.redaction.SecretRedactor

/**
 * [ScenarioConfiguration] reading the same configuration, with the same precedence, as the annotation `@Property` of
 * the scenarios in Kotlin.
 *
 * @param declarations properties declared by the scenario, by key. The other ones can be used as well, as texts.
 * @param overrides values of properties for a single campaign, taking precedence over [properties]
 */
internal class DeclaredScenarioConfiguration(
    private val properties: PropertyResolver,
    secretResolvers: Collection<SecretResolver>,
    private val declarations: Map<String, ConfigurationDeclaration>,
    private val overrides: Map<String, String> = emptyMap(),
    private val environment: (String) -> String? = System::getenv
) : ScenarioConfiguration {

    private val secretResolvers = secretResolvers.sortedBy { it.order }

    /**
     * Fails when a declared secret does not exist, or when a declared property is neither set nor has a default value,
     * even if the scenario does not use it. A secret cannot be overridden: its value would be transmitted in clear.
     */
    fun verify() {
        overrides.keys.firstOrNull { declarations[it]?.isSecret == true }?.let { key ->
            throw DescriptorException(
                declarations.getValue(key).location,
                "The secret '$key' cannot be set in the configuration of a campaign"
            )
        }
        declarations.values.forEach(::verify)
    }

    private fun verify(declaration: ConfigurationDeclaration) {
        val (description, value) = try {
            if (declaration.isSecret) "secret" to secret(declaration.key) else "configuration property" to property(declaration.key)
        } catch (e: IllegalArgumentException) {
            throw DescriptorException(declaration.location, e.message.orEmpty(), e)
        }
        if (value == null) {
            throw DescriptorException(declaration.location, "The $description '${declaration.key}' is required, but is not set")
        }
    }

    override fun property(key: String): Any? {
        val declaration = declarations[key]
        require(declaration?.isSecret != true) { "The property '$key' is declared as a secret, use: secret(\"$key\")" }
        val value = overrides[key] ?: properties.getProperty(key, String::class.java).orElse(null)
        return when {
            value == null -> declaration?.default
            declaration == null -> value
            else -> requireNotNull(ConfigurationDeclaration.convert(declaration.type, value)) {
                "The value of the configuration property '$key' is not a valid ${declaration.type.key}"
            }
        }
    }

    override fun secret(key: String): Secret? {
        // The key is used as a name of file.
        require(SECRET_KEY.matches(key)) {
            "The key '$key' of the secret is not valid, only letters, digits, '.', '-' and '_' are accepted"
        }
        return secretResolvers.asSequence().mapNotNull { it.resolve(key) }.firstOrNull()
            ?.also { SecretRedactor.register(it.value) }
    }

    override fun environmentVariable(name: String): String? = environment(name)

    private companion object {
        val SECRET_KEY = Regex("[A-Za-z0-9][A-Za-z0-9._-]*")
    }
}
