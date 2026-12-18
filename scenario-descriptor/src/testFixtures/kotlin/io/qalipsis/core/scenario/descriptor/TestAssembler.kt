/*
 * QALIPSIS
 * Copyright (C) 2026 AERIS IT Solutions GmbH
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

package io.qalipsis.core.scenario.descriptor

import io.micronaut.context.ApplicationContext
import io.qalipsis.api.scenario.ClasspathScenarioInitializer
import io.qalipsis.api.scenario.ConfiguredScenarioSpecification
import io.qalipsis.api.scenario.StartScenarioSpecification
import io.qalipsis.api.scenario.scenario
import io.qalipsis.core.redaction.SecretRedactor
import io.qalipsis.core.scenario.descriptor.binding.ScenarioAssembler
import io.qalipsis.core.scenario.descriptor.loader.DescriptorParser
import io.qalipsis.core.scenario.descriptor.loader.ScenarioDocument

/**
 * Creates the specifications of the declarative scenarios as when they are loaded, to test the binders of the steps.
 *
 * The properties are the configuration of the context of the binders, such as the values of the secrets.
 */
class TestAssembler(vararg properties: Pair<String, Any>) : AutoCloseable {

    private val context = ApplicationContext.run(properties.toMap())

    /**
     * Creates a scenario in YAML. Lines of the document: 1 for the format, 3 for the configuration, 5 for the first line
     * of the steps.
     */
    fun assemble(
        scenario: String = "", load: String = "- pipe:", background: String = "[]"
    ): ConfiguredScenarioSpecification {
        val configuration = scenario.removeSurrounding("{", "}").trim().let { if (it.isEmpty()) "" else ", $it" }
        val document = "qalipsis: 1\nscenario:\n  { name: test$configuration }\nload:\n" +
                "${load.trimIndent().trim('\n')}\nbackground: $background"
        return load {
            val root = DescriptorParser.parse("test.yaml", document).single().asObject()
            context.getBean(ScenarioAssembler::class.java).assemble(ScenarioDocument(root))
        }
    }

    /**
     * Creates a scenario in Kotlin.
     */
    fun create(specification: (StartScenarioSpecification) -> Unit): ConfiguredScenarioSpecification =
        load { specification(scenario { }) }

    /**
     * Executes the creation of a scenario as the initializer of the classpath does, and returns the resulting specification.
     */
    private fun load(creation: () -> Unit): ConfiguredScenarioSpecification {
        currentName.set(null, "test")
        creation()
        return currentSpecification.get(null) as ConfiguredScenarioSpecification
    }

    override fun close() {
        context.close()
        SecretRedactor.clear()
    }

    private companion object {

        val currentName = field("CURRENT_SCENARIO_NAME")

        val currentSpecification = field("CURRENT_SCENARIO_SPECIFICATION")

        /**
         * Gives access to a private static field of the initializer, which holds the scenario being created.
         */
        fun field(name: String) =
            ClasspathScenarioInitializer::class.java.getDeclaredField(name).also { it.trySetAccessible() }
    }
}
