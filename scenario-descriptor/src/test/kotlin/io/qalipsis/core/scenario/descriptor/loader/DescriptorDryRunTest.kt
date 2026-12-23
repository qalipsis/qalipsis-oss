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
import assertk.assertions.contains
import assertk.assertions.containsOnly
import assertk.assertions.hasMessage
import assertk.assertions.isEqualTo
import assertk.assertions.key
import assertk.assertions.prop
import io.micronaut.context.ApplicationContext
import io.mockk.every
import io.mockk.mockk
import io.qalipsis.api.scenario.ConfiguredScenarioSpecification
import io.qalipsis.api.scenario.Injector
import io.qalipsis.api.scenario.descriptor.DescriptorException
import org.junit.jupiter.api.AfterAll
import org.junit.jupiter.api.BeforeAll
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import java.time.Instant

internal class DescriptorDryRunTest {

    private val dryRun = DescriptorDryRun(mockk<Injector> {
        every { getBean(any<Class<Any>>()) } answers { context.getBean(firstArg<Class<Any>>()) }
    })

    @Test
    internal fun `given a valid document when verifying it then the specifications of all its scenarios are returned`() {
        val result = dryRun.verify(document("scenario: { name: first, minionsCount: 3 }\nload: [pipe: ]\n---\nqalipsis: 1\nscenario: { name: second }\nload: [pipe: ]\n"))

        assertThat(result).all {
            transform { it.keys }.containsOnly("first", "second")
            key("first").prop(ConfiguredScenarioSpecification::minionsCount).isEqualTo(3)
        }
    }

    @Test
    internal fun `given an invalid document when verifying it then the error is located`() {
        val error = assertThrows<DescriptorException> {
            dryRun.verify(document("scenario: { name: first }\nload:\n  - unknown.step:\n"))
        }

        assertThat(error.location.source to error.location.line).isEqualTo("uploaded.yaml" to 4)
    }

    @Test
    internal fun `given a scenario declared twice when verifying the document then it is rejected`() {
        val error = assertThrows<IllegalArgumentException> {
            dryRun.verify(document("scenario: { name: twice }\nload: [pipe: ]\n---\nqalipsis: 1\nscenario: { name: twice }\nload: [pipe: ]\n"))
        }

        assertThat(error).hasMessage("The scenarios twice are declared several times in uploaded.yaml")
    }

    @Test
    internal fun `given configuration without default when verifying the document without values then it is rejected`() {
        val error = assertThrows<DescriptorException> { dryRun.verify(document(REQUIRED_TARGET)) }

        assertThat(error.message.orEmpty()).contains("The configuration property 'target' is required, but is not set")
    }

    @Test
    internal fun `given the values of a campaign when verifying the document then only its scenarios are built with them`() {
        val result = dryRun.verify(document(REQUIRED_TARGET), mapOf("first" to mapOf("target" to "https://qalipsis.io")))

        assertThat(result.keys).containsOnly("first")
    }

    private fun document(content: String) = DescriptorContent("uploaded.yaml", "qalipsis: 1\n$content", Instant.EPOCH)

    companion object {

        // The second scenario cannot be built without a value for its target either.
        private const val REQUIRED_TARGET = "scenario: { name: first, configuration: { target: { description: Tested URL } } }\n" +
                "load: [pipe: ]\n---\nqalipsis: 1\nscenario: { name: second, configuration: { target: { description: Other URL } } }\n" +
                "load: [pipe: ]\n"

        private lateinit var context: ApplicationContext

        @BeforeAll
        @JvmStatic
        internal fun startContext() {
            context = ApplicationContext.run()
        }

        @AfterAll
        @JvmStatic
        internal fun stopContext() {
            context.close()
        }
    }
}
