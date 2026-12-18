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
import assertk.assertions.containsOnly
import assertk.assertions.isEqualTo
import assertk.assertions.isNotNull
import assertk.assertions.isNotSameInstanceAs
import assertk.assertions.isNull
import assertk.assertions.isTrue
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

internal class DescriptorSpecificationBuilderTest {

    private val injector = mockk<Injector> {
        every { getBean(any<Class<Any>>()) } answers { context.getBean(firstArg<Class<Any>>()) }
    }

    private val builder get() = context.getBean(DescriptorSpecificationBuilder::class.java)

    @Test
    internal fun `given a declarative scenario when building it with a configuration then the configuration is used`() {
        val specification = DescriptorDryRun(injector).verify(document()).getValue("configurable")

        val configured = builder.build(specification, mapOf("load.minions" to "7"))

        assertThat(configured).isNotNull().all {
            isNotSameInstanceAs(specification)
            prop(ConfiguredScenarioSpecification::minionsCount).isEqualTo(7)
            prop(ConfiguredScenarioSpecification::version).isEqualTo(specification.version)
        }
        assertThat(specification.minionsCount).isEqualTo(3)
    }

    @Test
    internal fun `given an invalid configuration when building the scenario then the error is located`() {
        val specification = DescriptorDryRun(injector).verify(document()).getValue("configurable")

        val error = assertThrows<DescriptorException> { builder.build(specification, mapOf("load.minions" to "many")) }

        assertThat(error.reason).isEqualTo("The value of the configuration property 'load.minions' is not a valid integer")
    }

    @Test
    internal fun `given a document of a campaign when building its scenario then it is built with the configuration`() {
        val specification = builder.build("configurable", document().content, mapOf("load.minions" to "9"))

        assertThat(specification.minionsCount).isEqualTo(9)
    }

    @Test
    internal fun `given a document of a campaign without the scenario when building it then it is refused`() {
        val error = assertThrows<IllegalArgumentException> { builder.build("other", document().content, emptyMap()) }

        assertThat(error.message).isEqualTo("The scenario other is not declared once in the document of the campaign")
    }

    @Test
    internal fun `given an uploaded document when building all its scenarios then they are built with their defaults`() {
        val specifications = builder.buildAll(document().content)

        assertThat(specifications.keys).containsOnly("configurable")
        assertThat(specifications.getValue("configurable").minionsCount).isEqualTo(3)
    }

    @Test
    internal fun `given an invalid uploaded document when building all its scenarios then the error is located`() {
        val error = assertThrows<DescriptorException> { builder.buildAll("qalipsis: 1\nscenario: { name: broken, minionsCount: many }") }

        assertThat(error.location.source).isEqualTo("document")
    }

    @Test
    internal fun `should list the types of the steps of the binders`() {
        assertThat(builder.stepTypes.containsAll(listOf("pipe", "returns"))).isTrue()
    }

    @Test
    internal fun `given a specification not built from a document when building it then nothing is returned`() {
        assertThat(builder.build(mockk(), mapOf("load.minions" to "7"))).isNull()
    }

    private fun document() = DescriptorContent(
        "uploaded.yaml", """
        qalipsis: 1
        scenario:
          name: configurable
          minionsCount: "{{ config.load.minions }}"
          configuration:
            load.minions: { type: integer, default: 3 }
        load: [pipe: ]
        """.trimIndent(), Instant.EPOCH
    )

    companion object {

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
