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

import assertk.assertThat
import assertk.assertions.containsExactly
import assertk.assertions.isEqualTo
import assertk.assertions.isNull
import io.qalipsis.api.scenario.descriptor.DescriptorException
import io.qalipsis.api.scenario.descriptor.RecordTemplates
import io.qalipsis.api.scenario.descriptor.expression.EvaluationScope
import io.qalipsis.core.scenario.descriptor.TestAssembler
import io.qalipsis.core.scenario.descriptor.TestRecordsBinder
import org.junit.jupiter.api.AfterAll
import org.junit.jupiter.api.BeforeAll
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.Arguments
import org.junit.jupiter.params.provider.MethodSource

internal class RecordTemplatesTest {

    @Test
    internal fun `should create the listed records, written in full or short form`() {
        val records = bind("{ records: [ { key: '{{ input.id }}', value: 'v-{{ input.name }}' }, 'k-{{ input.id }}' ] }")

        assertThat(records!!.evaluate(EvaluationScope(mapOf("id" to 7, "name" to "seven")))).containsExactly(
            mapOf("key" to 7L, "value" to "v-seven"),
            mapOf("key" to "k-7")
        )
    }

    @Test
    internal fun `should create a record for each item, with the default name of variable`() {
        val records = bind("{ forEach: input.items, record: { key: '{{ item.id }}', value: '{{ input.name }}' } }")

        assertThat(records!!.evaluate(EvaluationScope(mapOf("items" to listOf(mapOf("id" to 1), mapOf("id" to 2)), "name" to "n"))))
            .containsExactly(mapOf("key" to 1L, "value" to "n"), mapOf("key" to 2L, "value" to "n"))
    }

    @Test
    internal fun `should create a record for each item, with a named variable and a record in short form`() {
        val records = bind("{ forEach: input, as: order, record: 'order-{{ order }}' }")

        assertThat(records!!.evaluate(EvaluationScope(listOf("a", "b"))))
            .containsExactly(mapOf("key" to "order-a"), mapOf("key" to "order-b"))
    }

    @Test
    internal fun `should accept the absence of optional records`() {
        assertThat(bind("{ optional: true }")).isNull()
    }

    @ParameterizedTest
    @MethodSource("errors")
    internal fun `should refuse a wrong declaration with its location`(step: String, message: String) {
        val exception = assertThrows<DescriptorException> { assembler.assemble(load = "- pipe:\n- test.records: $step") }

        assertThat(exception.message).isEqualTo("test.yaml:$message")
    }

    private fun bind(step: String): RecordTemplates? {
        TestRecordsBinder.templates = null
        assembler.assemble(load = "- pipe:\n- test.records: $step")
        return TestRecordsBinder.templates
    }

    companion object {

        private lateinit var assembler: TestAssembler

        @BeforeAll
        @JvmStatic
        internal fun start() {
            assembler = TestAssembler()
        }

        @AfterAll
        @JvmStatic
        internal fun close() {
            assembler.close()
        }

        @JvmStatic
        fun errors() = listOf(
            Arguments.of("{}", "6:17: One of the properties records, forEach is expected"),
            Arguments.of("{ records: [ k ], forEach: input }", "6:35: The properties 'records' and 'forEach' cannot be used together"),
            Arguments.of("{ records: [ k ], as: x }", "6:35: The property 'as' is only used with 'forEach'"),
            Arguments.of("{ optional: true, record: k }", "6:35: The property 'record' is only used with 'forEach'"),
            Arguments.of("{ forEach: input }", "6:17: The property 'record' is missing"),
            Arguments.of("{ forEach: input, as: input, record: k }", "6:39: The name of variable 'input' is not valid"),
            Arguments.of("{ records: [ { value: v } ] }", "6:30: The property 'key' is missing"),
        )
    }
}
