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

import assertk.all
import assertk.assertThat
import assertk.assertions.hasSize
import assertk.assertions.isEqualTo
import assertk.assertions.isNotEqualTo
import assertk.assertions.isNull
import assertk.assertions.matches
import assertk.assertions.prop
import io.qalipsis.api.scenario.descriptor.DescriptorException
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.CsvSource
import java.time.Instant

internal class DescriptorScenarioLoaderTest {

    @Test
    internal fun `should create a loader for each document`() {
        val loaders = createAll(
            """
            qalipsis: 1
            scenario: { name: first, description: The first one, version: 1.10 }
            load: [ pipe: ]
            ---
            qalipsis: 1
            scenario: { name: second }
            load: [ pipe: ]
            """.trimIndent()
        )

        assertThat(loaders).hasSize(2)
        assertThat(loaders[0]).all {
            prop(DescriptorScenarioLoader::name).isEqualTo("first")
            prop(DescriptorScenarioLoader::description).isEqualTo("The first one")
            prop(DescriptorScenarioLoader::version).isEqualTo("1.10")
            prop(DescriptorScenarioLoader::builtAt).isEqualTo(Instant.EPOCH)
        }
        assertThat(loaders[1]).all {
            prop(DescriptorScenarioLoader::name).isEqualTo("second")
            prop(DescriptorScenarioLoader::description).isNull()
            prop(DescriptorScenarioLoader::version).matches(Regex("[0-9a-f]{12}"))
            transform { it.toString() }.isEqualTo("test.yaml:5:1")
        }
    }

    @Test
    internal fun `should change the default version when the content changes`() {
        val content = "qalipsis: 1\nscenario: { name: first }\nload: [ pipe: ]"
        val version = createAll(content).single().version

        assertThat(createAll(content).single().version).isEqualTo(version)
        assertThat(createAll("$content\n").single().version).isNotEqualTo(version)
    }

    @ParameterizedTest
    @CsvSource(
        delimiter = '|', quoteCharacter = '`', value = [
            "{ scenario: { name: a }, load: [] } | test.yaml:1:1: The property 'qalipsis' is missing",
            "{ qalipsis: 2, scenario: { name: a }, load: [] } | test.yaml:1:13: The version '2' of the format is not supported, expected: 1",
            "{ qalipsis: 1, load: [] } | test.yaml:1:1: The property 'scenario' is missing",
            "{ qalipsis: 1, scenario: { name: a } } | test.yaml:1:1: The property 'load' is missing",
            "{ qalipsis: 1, scenario: { name: Bad Name }, load: [] } | test.yaml:1:34: The scenario name 'Bad Name' is not a valid kebab-case string",
            "{ qalipsis: 1, scenario: { }, load: [] } | test.yaml:1:26: The property 'name' is missing",
            "{ qalipsis: 1, scenario: { name: a }, load: { } } | test.yaml:1:45: A list is expected, but was an object",
            "{ qalipsis: 1, scenario: a, load: [] } | test.yaml:1:26: An object is expected, but was 'a'",
            "[] | test.yaml:1:1: An object is expected, but was a list"
        ]
    )
    internal fun `should refuse an invalid document`(content: String, message: String) {
        assertThat(assertThrows<DescriptorException> { createAll(content) }.message).isEqualTo(message)
    }

    /**
     * Creates the loaders of all the scenarios of a file named `test.yaml`.
     */
    private fun createAll(content: String) = DescriptorScenarioLoader.createAll(DescriptorFile("test.yaml", content, Instant.EPOCH))
}
