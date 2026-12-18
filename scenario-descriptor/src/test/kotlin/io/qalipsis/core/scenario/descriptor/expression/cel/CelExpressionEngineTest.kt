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

package io.qalipsis.core.scenario.descriptor.expression.cel

import assertk.all
import assertk.assertThat
import assertk.assertions.isEqualTo
import assertk.assertions.isInstanceOf
import assertk.assertions.isNull
import assertk.assertions.isSameInstanceAs
import assertk.assertions.prop
import com.fasterxml.jackson.module.kotlin.jacksonObjectMapper
import io.qalipsis.api.scenario.descriptor.expression.EvaluationScope
import io.qalipsis.api.scenario.descriptor.expression.ExpressionCompilationException
import io.qalipsis.api.scenario.descriptor.expression.ExpressionEvaluationException
import io.qalipsis.core.scenario.descriptor.expression.NotIntrospected
import io.qalipsis.core.scenario.descriptor.expression.ReadCountingList
import io.qalipsis.core.scenario.descriptor.expression.Samples
import io.qalipsis.core.scenario.descriptor.expression.TemplateCompiler
import java.util.concurrent.TimeUnit
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.Arguments
import org.junit.jupiter.params.provider.MethodSource

internal class CelExpressionEngineTest {

    private val engine = CelExpressionEngine()

    @ParameterizedTest(name = "{0}")
    @MethodSource("expressions")
    fun `should evaluate the expression`(source: String, input: Any?, expected: Any?) {
        assertThat(engine.compile(source).evaluate(EvaluationScope(input))).isEqualTo(expected)
    }

    @Test
    internal fun `should return the original object and not a copy`() {
        val result = engine.compile("input.response.body").evaluate(EvaluationScope(Samples.httpResult))
        assertThat(result).isSameInstanceAs(Samples.order)
    }

    @Test
    internal fun `should use the declared variables`() {
        val expression = engine.compile("input + record.value", setOf("input", "record"))
        assertThat(expression.evaluate(EvaluationScope(1, mapOf("record" to mapOf("value" to 2))))).isEqualTo(3L)
    }

    @Test
    internal fun `should locate the errors at compilation`() {
        assertThat(assertThrows<ExpressionCompilationException> { engine.compile("input.a == other") }).all {
            prop(ExpressionCompilationException::line).isEqualTo(1)
            prop(ExpressionCompilationException::column).isEqualTo(12)
        }
        assertThrows<ExpressionCompilationException> { engine.compile("input ==") }
        assertThrows<ExpressionCompilationException> { engine.compile("unknown(input)") }
    }

    @Test
    internal fun `should fail at evaluation when the field cannot be read`() {
        assertThrows<ExpressionEvaluationException> {
            engine.compile("input.unknown == 1").evaluate(EvaluationScope(Samples.order))
        }
        assertThrows<ExpressionEvaluationException> {
            engine.compile("input.value == 1").evaluate(EvaluationScope(NotIntrospected(1)))
        }
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("listAccesses")
    internal fun `should read only the required items of the lists`(source: String, input: (List<Long>) -> Any, reads: Int) {
        val list = ReadCountingList(1_000)

        engine.compile(source).evaluate(EvaluationScope(input(list)))

        assertThat(list.reads).isEqualTo(reads)
    }

    @Test
    internal fun `should render the templates`() {
        val compiler = TemplateCompiler(engine)
        val scope = EvaluationScope(Samples.order)
        assertThat(compiler.compile("/orders/{{ input.id }}?sku={{ lowercase(input.sku) }}").evaluate(scope))
            .isEqualTo("/orders/42?sku=sku-1")
        assertThat(compiler.compile("{{ input.id }}").evaluate(scope)).isEqualTo(42L)
        assertThat(compiler.compile("{{ input.comment }}").evaluate(scope)).isNull()
        assertThat(compiler.compile("Bearer {{ input.comment }}").evaluate(scope)).isEqualTo("Bearer null")
        assertThat(compiler.compile("Bearer {{ default(input.comment, '') }}").evaluate(scope)).isEqualTo("Bearer ")
        assertThat(compiler.compile("{{ {'a': {'b': 1} } }}").evaluate(scope)).isEqualTo(mapOf("a" to mapOf("b" to 1L)))
        assertThat(assertThrows<Exception> { compiler.compile("a {{ input") })
            .isInstanceOf(ExpressionCompilationException::class)
    }

    companion object {

        // Detects whether CEL converts the entire lists at each access, which depends on one of its internal classes.
        @JvmStatic
        fun listAccesses() = listOf(
            listAccess("input[500]", 1) { it },
            listAccess("size(input)", 0) { it },
            listAccess("input.items[500]", 1) { mapOf("items" to it) },
            listAccess("input.first[500]", 1) { it to 1 },
            listAccess("input[0][500]", 1) { listOf(it) },
            listAccess("default(input, [])[500]", 1) { it },
            listAccess("count(input, x, x > 10)", 1_000) { it }
        )

        /**
         * Expects a number of items read from a list of numbers, which the function `input` wraps into the input of the expression.
         */
        private fun listAccess(source: String, reads: Int, input: (List<Long>) -> Any) = Arguments.of(source, input, reads)

        /**
         * Provides the expression, its input and the expected result.
         */
        @JvmStatic
        fun expressions() = listOf(
            // Numbers.
            Arguments.of("input > 10", 12, true),
            Arguments.of("input > 10.5", 12, true),
            Arguments.of("input * 2", 12, 24L),
            // Beans, through an interface implemented by an internal class.
            Arguments.of("input.response.status.code == 200", Samples.httpResult, true),
            Arguments.of("input.response.body.customer", Samples.httpResult, "ACME"),
            Arguments.of("input.response.headers['content-type']", Samples.httpResult, "application/json"),
            Arguments.of("size(input.response.bodyBytes)", Samples.httpResult, 3L),
            Arguments.of("has(input.response.body)", Samples.httpResult, true),
            // Times.
            Arguments.of("input.timeToLastByte < duration('1s')", Samples.httpResult, true),
            Arguments.of("input.createdAt > timestamp('2026-01-01T00:00:00Z')", Samples.order, true),
            // Nulls.
            Arguments.of("input == null", null, true),
            Arguments.of("input.comment == null", Samples.order, true),
            Arguments.of("input.a == null", mapOf("a" to null), true),
            Arguments.of("default(input.comment, 'none')", Samples.order, "none"),
            Arguments.of("lowercase(input.comment)", Samples.order, null),
            // Containers.
            Arguments.of("input.first + input.second", 1 to 2, 3L),
            Arguments.of("input.a.b[1]", mapOf("a" to mapOf("b" to listOf(1, 2))), 2L),
            Arguments.of("input[1]", mapOf(1 to "x"), "x"),
            // Keys unknown to CEL are read by their name.
            Arguments.of("input.device_name", mapOf(ColumnName("device_name") to "D1"), "D1"),
            Arguments.of("input['device_name']", mapOf(ColumnName("device_name") to "D"), "D"),
            Arguments.of("input.SECONDS", mapOf(TimeUnit.SECONDS to "S"), "S"),
            Arguments.of("'device_name' in input && !('other' in input)", mapOf(ColumnName("device_name") to 1), true),
            Arguments.of("map(input, k, k)", mapOf(ColumnName("device_name") to 1, TimeUnit.SECONDS to 2, 3 to 3), listOf("device_name", "SECONDS", 3L)),
            // Values read by index used with an operator.
            Arguments.of("input['a'] + input.b", mapOf("a" to "D", "b" to "1"), "D1"),
            Arguments.of("input['a'] + input['b']", mapOf("a" to 1.5, "b" to 2.0), 3.5),
            Arguments.of("input[0] + input[1]", listOf("a", "b"), "ab"),
            Arguments.of("input.a[0] * 2 > input['b']", mapOf("a" to listOf(3), "b" to 5), true),
            Arguments.of("{'id': input.id, 'tags': input.tags}", Samples.order, mapOf("id" to 42L, "tags" to listOf("a", "b"))),
            Arguments.of(
                "input.a[0].b == 'x' && input.c == null", jacksonObjectMapper().readTree("""{"a":[{"b":"x"}],"c":null}"""), true
            ),
            // Global macros and functions.
            Arguments.of("map(input, x, x * 2)", listOf(1, 2, 3), listOf(2L, 4L, 6L)),
            Arguments.of("map([null, 'A'], x, lowercase(x))", null, listOf(null, "a")),
            Arguments.of("filter(input, x, x > 1)", listOf(1, 2, 3), listOf(2, 3).map { it.toLong() }),
            Arguments.of("all(input, x, x > 1)", listOf(1, 2, 3), false),
            Arguments.of("exists(input, x, x > 1)", listOf(1, null, 3), true),
            Arguments.of("count(input, x, x > 1)", listOf(1, 2, 3), 2L),
            Arguments.of("map(filter(input, x, x > 1), y, toString(y))", listOf(1, 2, 3), listOf("2", "3")),
            // Standard macros of CEL, called on their receiver.
            Arguments.of("input.items.all(i, i.price > 0)", mapOf("items" to listOf(mapOf("price" to 1), mapOf("price" to 2))), true),
            Arguments.of("input.all(x, x > 1)", listOf(1, 2, 3), false),
            Arguments.of("input.exists(x, x > 2)", listOf(1, 2, 3), true),
            Arguments.of("input.exists_one(x, x > 1)", listOf(1, 2, 3), false),
            Arguments.of("input.map(x, x * 2)", listOf(1, 2), listOf(2L, 4L)),
            Arguments.of("input.map(x, x > 1, x * 2)", listOf(1, 2), listOf(4L)),
            Arguments.of("input.filter(x, x > 1)", listOf(1, 2, 3), listOf(2L, 3L)),
            Arguments.of("{'a': 1, 'b': 2}.all(k, k != 'c')", null, true),
            Arguments.of("has(input.comment)", mapOf("comment" to "x"), true),
            Arguments.of("toJson({'a': input.tags, 'b': input.comment})", Samples.order, """{"a":["a","b"],"b":null}"""),
            Arguments.of("toInt('12') + 1", null, 13L),
            // Examples of the documentation.
            Arguments.of("input.response.body.price > 12", Samples.httpResult, true),
            Arguments.of("input.response.body.price * 1.2", Samples.httpResult, 15.0),
            Arguments.of("lowercase('SKU-1')", null, "sku-1"),
            Arguments.of("uppercase('eur')", null, "EUR"),
            Arguments.of("toInt(4.7)", null, 4L),
            Arguments.of("toString(42)", null, "42"),
            Arguments.of("toJson({'id': 1})", null, """{"id":1}""")
        )
    }

    /**
     * Key of a map that is neither a text, nor a number, nor an enum, as the identifiers of columns of a database driver.
     */
    private class ColumnName(private val name: String) {
        override fun toString() = name
    }
}
