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

import assertk.all
import assertk.assertThat
import assertk.assertions.isEqualTo
import assertk.assertions.isSameInstanceAs
import io.micronaut.core.annotation.Introspected
import io.micronaut.core.convert.ConversionService
import io.micronaut.core.type.Argument
import io.micronaut.runtime.converters.time.TimeConverterRegistrar
import io.micronaut.core.convert.MutableConversionService
import io.qalipsis.api.executionprofile.CompletionMode
import io.qalipsis.api.scenario.descriptor.DescriptorException
import io.qalipsis.api.scenario.descriptor.DescriptorNode
import io.qalipsis.api.scenario.descriptor.expression.EvaluationScope
import io.qalipsis.core.scenario.descriptor.expression.cel.CelExpressionEngine
import io.qalipsis.core.scenario.descriptor.loader.DescriptorParser
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.Arguments
import org.junit.jupiter.params.provider.MethodSource
import java.time.Duration

internal class NodeConverterTest {

    private val converter = NodeConverter(CelExpressionEngine(), conversionService)

    @ParameterizedTest
    @MethodSource("validValues")
    internal fun `should convert the value`(source: String, expected: Any) {
        assertThat(converter.value(parse(source), Argument.of(expected.javaClass))).isEqualTo(expected)
    }

    @ParameterizedTest
    @MethodSource("invalidValues")
    internal fun `should refuse the value`(source: String, type: Class<Any>, message: String) {
        val exception = assertThrows<DescriptorException> { converter.value(parse(source), Argument.of(type)) }
        assertThat(exception.message).isEqualTo("test.yaml:1:1: $message")
    }

    @Test
    internal fun `should evaluate the templates of a tree at runtime`() {
        val template = converter.template(parse("{ a: ['x-{{ input.id }}', 2], b: '{{ input.id }}' }"), setOf("input"))

        assertThat(template.evaluate(EvaluationScope(mapOf("id" to 3)))).isEqualTo(mapOf("a" to listOf("x-3", 2), "b" to 3L))
    }

    @Test
    internal fun `should locate an invalid expression`() {
        val node = parse("a:\n  b: input ==").asObject().required("a").asObject().required("b")
        val location = assertThrows<DescriptorException> { converter.expression(node, setOf("input")) }.location

        assertThat(location.toString()).isEqualTo("test.yaml:2:6")
    }

    @Test
    internal fun `should bind the properties of a bean`() {
        // given
        val bean = Configuration()
        val readOnly = bean.readOnly

        // when
        converter.bindBean(
            bean, parse(
                """
                text: 1.10
                timeout: 2s
                mode: hard
                hosts: [a, b]
                counts: { x: 1 }
                nested: { text: "{{ 'n' + '1' }}" }
                readOnly: { text: kept }
                """.trimIndent()
            ).asObject()
        )

        // then
        assertThat(bean).all {
            transform { it.text }.isEqualTo("1.10")
            transform { it.timeout }.isEqualTo(Duration.ofSeconds(2))
            transform { it.mode }.isEqualTo(CompletionMode.HARD)
            transform { it.hosts }.isEqualTo(listOf("a", "b"))
            transform { it.counts }.isEqualTo(mapOf("x" to 1))
            transform { it.nested?.text }.isEqualTo("n1")
            transform { it.readOnly }.isSameInstanceAs(readOnly)
            transform { it.readOnly.text }.isEqualTo("kept")
        }
    }

    @Test
    internal fun `should locate the errors of a bean`() {
        /**
         * Returns the message of the error thrown when binding the source to a bean.
         */
        fun errorOf(source: String) =
            assertThrows<DescriptorException> { converter.bindBean(Configuration(), parse(source).asObject()) }.message

        assertThat(errorOf("nested:\n  unknown: 1")).isEqualTo("test.yaml:2:3: The property 'unknown' is unknown, expected: text")
        assertThat(errorOf("timeout: soon")).isEqualTo("test.yaml:1:10: The value 'soon' is not a valid Duration")
        assertThat(errorOf("fixed: 1")).isEqualTo("test.yaml:1:8: The property 'fixed' cannot be set")
    }

    /**
     * Parses a YAML value. A value that is not a document on its own, such as a text, is wrapped into a list.
     */
    private fun parse(source: String): DescriptorNode = DescriptorParser.parse("test.yaml", source).singleOrNull()
        ?: DescriptorParser.parse("test.yaml", "[$source]").single().asList().items.single()

    @Introspected
    class Configuration {
        var text: String? = null
        var timeout: Duration? = null
        var mode: CompletionMode? = null
        var hosts: List<String> = emptyList()
        var counts: Map<String, Int> = emptyMap()
        var nested: Nested? = null
        val readOnly = Nested()
        val fixed = 0
    }

    @Introspected
    class Nested {
        var text: String? = null
    }

    companion object {

        private val conversionService: ConversionService =
            MutableConversionService.create().also { TimeConverterRegistrar().register(it) }

        /**
         * Provides the YAML source and the expected value, whose type is the one to convert to.
         */
        @JvmStatic
        fun validValues() = listOf(
            Arguments.of("12", 12L),
            Arguments.of("'12'", 12),
            Arguments.of("12", 12.0),
            Arguments.of("1.10", "1.10"),
            Arguments.of("true", "true"),
            Arguments.of("'false'", false),
            Arguments.of("500ms", Duration.ofMillis(500)),
            Arguments.of("PT2S", Duration.ofSeconds(2)),
            Arguments.of("graceful", CompletionMode.GRACEFUL),
            Arguments.of("GraceFul", CompletionMode.GRACEFUL),
            Arguments.of("'{{ 2 * 3 }}'", 6),
            Arguments.of("'a{{ 2 * 3 }}'", "a6")
        )

        /**
         * Provides the YAML source, the type to convert to, and the expected error.
         */
        @JvmStatic
        fun invalidValues() = listOf(
            Arguments.of("text", Int::class.javaObjectType, "The value 'text' is not a valid Integer"),
            Arguments.of("1.5", Int::class.javaObjectType, "The value '1.5' is not a valid Integer"),
            Arguments.of("3000000000", Int::class.javaObjectType, "The value '3000000000' is not a valid Integer"),
            Arguments.of("maybe", Boolean::class.javaObjectType, "The value 'maybe' is not a valid Boolean"),
            Arguments.of("other", CompletionMode::class.java, "The value 'other' is not a valid CompletionMode"),
            Arguments.of(
                "'{{ input }}'", String::class.java,
                "The value has to be known when the scenario is loaded, it cannot depend on the input, the context or a random value"
            ),
            Arguments.of(
                "'{{ uuid() }}'", String::class.java,
                "The value has to be known when the scenario is loaded, it cannot depend on the input, the context or a random value"
            ),
            Arguments.of(
                "'{{ other }}'", String::class.java,
                "undeclared reference to 'other' (in container '') (line 1, column 1 of the expression)"
            )
        )
    }
}
