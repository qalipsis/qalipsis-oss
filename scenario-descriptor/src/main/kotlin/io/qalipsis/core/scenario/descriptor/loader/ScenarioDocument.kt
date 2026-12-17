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

package io.qalipsis.core.scenario.descriptor.loader

import io.qalipsis.api.scenario.descriptor.DescriptorNode
import io.qalipsis.api.scenario.descriptor.ObjectNode
import io.qalipsis.api.scenario.descriptor.SourceLocation
import io.qalipsis.api.scenario.descriptor.properties
import io.qalipsis.core.scenario.descriptor.configuration.ConfigurationDeclaration

/**
 * Document describing a scenario, whose structure was verified.
 *
 * @property scenario configuration of the scenario
 * @property configuration configuration properties and secrets expected by the scenario, by key
 * @property load chain of steps under load
 * @property background chains of steps that are not under load
 */
internal class ScenarioDocument(root: ObjectNode) {

    val location: SourceLocation = root.location

    val scenario: ObjectNode

    val configuration: Map<String, ConfigurationDeclaration>

    val load: DescriptorNode

    val background: List<DescriptorNode>

    val expressionLanguage: DescriptorNode?

    val name: String

    val description: String?

    val version: String?

    init {
        DECLARATION.validate(root)
        root.required(FORMAT_VERSION).asScalar().let {
            if (it.value != SUPPORTED_FORMAT) {
                throw it.error("The version '${it.text}' of the format is not supported, expected: $SUPPORTED_FORMAT")
            }
        }
        scenario = root.required("scenario").asObject()
        configuration = ConfigurationDeclaration.parse(scenario[CONFIGURATION]?.asObject())
        load = root.required("load")
        background = root["background"]?.asList()?.items.orEmpty()
        expressionLanguage = root["expressionLanguage"]

        val nameNode = scenario.required("name").asScalar()
        name = nameNode.text
        if (!NAME_FORMAT.matches(name)) {
            throw nameNode.error("The scenario name '$name' is not a valid kebab-case string")
        }
        description = scenario["description"]?.asScalar()?.text
        // The version is kept as it was written: 1.10 is not 1.1.
        version = scenario["version"]?.asScalar()?.text?.takeUnless(String::isBlank)
    }

    companion object {

        private const val FORMAT_VERSION = "qalipsis"

        private const val CONFIGURATION = "configuration"

        private const val SUPPORTED_FORMAT = 1

        // Same rule as for the scenarios in Kotlin.
        private val NAME_FORMAT = Regex("^[-a-z0-9]+$")

        val DECLARATION = properties {
            value(FORMAT_VERSION, Int::class, "Version of the format", required = true)
            value("expressionLanguage", String::class, "Language of the expressions, defaults to cel")
            obj("scenario", "Configuration of the scenario", required = true) {
                value("name", String::class, "Unique name of the scenario, in kebab-case", required = true)
                value("description", String::class, "Description of the scenario")
                value("version", String::class, "Version of the scenario, defaults to a hash of the file")
                value("minionsCount", Int::class, "Default number of minions, defaults to 1")
                map(CONFIGURATION, "Configuration properties and secrets expected by the scenario, by key")
                any("retry", "Default retry policy of the steps: `none`, or an object with the key `backoff`")
                any("profile", "Execution profile, defaults to `immediate`")
                map("defaults", "Default configuration of the steps of the plugins, by namespace")
            }
            steps("load", "Chain of steps under load", required = true)
            steps("background", "Chains of steps that are not under load: each item is a step or a list of steps")
        }
    }
}
