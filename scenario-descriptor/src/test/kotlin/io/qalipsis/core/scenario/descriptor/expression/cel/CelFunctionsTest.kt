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
import assertk.assertions.doesNotContain
import assertk.assertions.isBetween
import assertk.assertions.isEmpty
import assertk.assertions.isEqualTo
import assertk.assertions.isFalse
import assertk.assertions.isIn
import assertk.assertions.isNotEqualTo
import assertk.assertions.isNotNull
import assertk.assertions.isNull
import assertk.assertions.matches
import io.qalipsis.api.scenario.descriptor.expression.EvaluationScope
import io.qalipsis.api.scenario.descriptor.expression.ExpressionCompilationException
import io.qalipsis.api.scenario.descriptor.expression.ExpressionEvaluationException
import io.qalipsis.core.scenario.descriptor.expression.Samples
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.Arguments
import org.junit.jupiter.params.provider.MethodSource
import org.junit.jupiter.params.provider.ValueSource
import java.math.BigDecimal
import java.time.Duration
import java.time.Instant
import java.time.LocalDate

internal class CelFunctionsTest {

    private val engine = CelExpressionEngine()

    @ParameterizedTest(name = "{0}")
    @MethodSource("results")
    internal fun `should call the function`(source: String, input: Any?, expected: Any?) {
        assertThat(evaluate(source, input)).isEqualTo(expected)
    }

    @ParameterizedTest(name = "{0}")
    @ValueSource(
        strings = [
            "toString(input)", "toInt(input)", "toLong(input)", "toDouble(input)", "toDecimal(input)", "toBool(input)",
            "toDuration(input)", "toInstant(input)", "toBytes(input)", "toBytes(input, 'UTF-8')",
            "coalesce(input, input)", "default(input, input)", "get(input, 'a')",
            "lowercase(input)", "uppercase(input)", "capitalize(input)", "trim(input)", "length(input)",
            "substring(input, 1)", "substring(input, 1, 2)", "substring('a', input)", "indexOf(input, 'a')", "indexOf('a', input)",
            "contains(input, 'a')", "contains(['a'], input)", "startsWith(input, 'a')", "endsWith(input, 'a')",
            "replace(input, 'a', 'b')", "replace('a', 'a', input)", "replaceRegex(input, 'a', 'b')", "matches(input, 'a')",
            "split(input, ',')", "join(input, ',')", "padLeft(input, 1, ' ')", "padRight(input, 1, ' ')", "repeat(input, 2)",
            "format(input, 1)", "base64(input)", "base64Decode(input)", "hex(input)", "hexDecode(input)", "urlEncode(input)",
            "urlDecode(input)", "md5(input)", "sha1(input)", "sha256(input)", "hmacSha256(input, 'a')", "hmacSha256('a', input)",
            "hash(input)", "fromJson(input)", "jsonPath(input, '$.a')", "size(input)", "first(input)", "last(input)", "at(input, 0)",
            "keys(input)", "values(input)", "sort(input)", "distinct(input)", "flatten(input)", "range(input, 1)", "sum(input)",
            "avg(input)", "abs(input)", "min(input)", "min(1, input)", "max([1, input])", "round(input)", "round(input, 1)",
            "floor(input)", "ceil(input)", "pow(input, 2)", "toMillis(input)", "formatDate(input, 'yyyy')",
            "parseDate(input, 'yyyy')", "plus(input, '1s')", "minus(now(), input)", "random(input, 1)", "randomString(input)",
            "pick(input)"
        ]
    )
    internal fun `should propagate the null values`(source: String) {
        assertThat(evaluate(source, null)).isNull()
    }

    @Test
    internal fun `should test all the functions`() {
        val sources = results().map { it.get()[0] as String } + VOLATILE
        val functions = CelFunctions.macros.map { it.function }

        assertThat(functions.filter { name -> sources.none { Regex("\\b$name\\(").containsMatchIn(it) } }).isEmpty()
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("failures")
    internal fun `should fail at evaluation with the name of the function known by the users`(source: String, input: Any?) {
        val message = assertThrows<ExpressionEvaluationException> { evaluate(source, input) }.message!!

        assertThat(message).doesNotContain("qalipsis_")
    }

    @Test
    internal fun `should refuse a wrong number of arguments`() {
        assertThat(assertThrows<ExpressionCompilationException> { engine.compile("1 + substring(input)") }).all {
            transform { it.message }.isEqualTo("The function 'substring' expects 2 to 3 arguments, but got 1")
            transform { it.column }.isBetween(5, 14)
        }
        assertThat(assertThrows<ExpressionCompilationException> { engine.compile("min()") }.message)
            .isEqualTo("The function 'min' expects at least 1 argument(s), but got 0")
        assertThat(assertThrows<ExpressionCompilationException> { engine.compile("uuid(1)") }.message)
            .isEqualTo("The function 'uuid' expects 0 argument(s), but got 1")
    }

    @Test
    internal fun `should return different values at each call`() {
        VOLATILE.forEach { assertThat(engine.compile(it, emptySet()).isConstant, it).isFalse() }

        val uuid = engine.compile("uuid()", emptySet())
        assertThat(uuid.evaluate(SCOPE)).isNotEqualTo(uuid.evaluate(SCOPE))
        val random = engine.compile("random(1, 3)")
        assertThat(List(1_000) { random.evaluate(SCOPE) }.toSet()).isEqualTo(setOf(1L, 2L, 3L))
        assertThat(evaluate("randomDouble()", null) as Double).isBetween(0.0, 1.0)
        assertThat(evaluate("randomString(12)", null) as String).matches(Regex("[a-zA-Z0-9]{12}"))
        assertThat(evaluate("randomString(12, 'ab')", null) as String).matches(Regex("[ab]{12}"))
        assertThat(evaluate("pick(['a', 'b'])", null)).isNotNull().isIn("a", "b")
        assertThat(evaluate("pick([])", null)).isNull()
        val now = Instant.now()
        assertThat(evaluate("now()", null) as Instant).isBetween(now, now.plusSeconds(10))
        assertThat(evaluate("nowMillis()", null) as Long).isBetween(now.toEpochMilli(), now.toEpochMilli() + 10_000)
    }

    /**
     * Evaluates the expression and converts the arrays of bytes into lists, to make them comparable.
     */
    private fun evaluate(source: String, input: Any?) = engine.compile(source).evaluate(EvaluationScope(input)).let {
        // The arrays are not compared by content.
        (it as? ByteArray)?.toList() ?: it
    }

    private companion object {

        val SCOPE = EvaluationScope(null)

        val VOLATILE = listOf(
            "uuid()", "random(1, 6)", "randomDouble()", "randomString(8)", "pick(['a'])", "now()", "nowMillis()"
        )

        /**
         * Describes the expected result of an expression, which does not need any input in most of the cases.
         */
        fun result(source: String, expected: Any?, input: Any? = null): Arguments = Arguments.of(source, input, expected)

        /**
         * Provides the expression and the input making it fail.
         */
        @JvmStatic
        fun failures() = listOf(
            Arguments.of("toInt(input)", "abc"),
            Arguments.of("toInt(input)", "4.7"),
            Arguments.of("toBool(input)", "yes"),
            Arguments.of("toDuration(input)", "soon"),
            Arguments.of("first(input)", 1),
            Arguments.of("sum(input)", listOf("a")),
            Arguments.of("max(input, 'a')", 1),
            Arguments.of("repeat(input, 1000001)", "a"),
            Arguments.of("range(0, input)", 1_000_001),
            Arguments.of("padLeft(input, 3, 'ab')", "a"),
            Arguments.of("jsonPath(input, '$..a')", "{}"),
            Arguments.of("get(input, 'a[')", emptyMap<String, Any>()),
            Arguments.of("hexDecode(input)", "abc"),
            Arguments.of("random(input, 1)", 2),
            Arguments.of("matches(input, '[')", "a")
        )

        /**
         * Provides the expression, its input and the expected result.
         */
        @JvmStatic
        fun results(): List<Arguments> = listOf(
            // Conversion.
            result("toString(42)", "42"),
            result("toString(input)", "abc", "abc".toByteArray()),
            result("toString(toDecimal('10.50'))", "10.50"),
            result("toInt(' 42 ')", 42L),
            result("toInt(-4.7)", -4L),
            result("toInt('abc', 0)", 0L),
            result("toInt(input, 5)", 5L),
            result("toInt('7', 5)", 7L),
            result("toLong(input)", 42L, BigDecimal("42.9")),
            result("toDouble('1.5')", 1.5),
            result("toDouble(2)", 2.0),
            result("toDecimal('10.50')", BigDecimal("10.50")),
            result("toDecimal(2)", BigDecimal("2")),
            result("toBool('TRUE')", true),
            result("toBool(false)", false),
            result("toDuration('500ms')", Duration.ofMillis(500)),
            result("toDuration('1.5s')", Duration.ofMillis(1500)),
            result("toDuration('2d')", Duration.ofDays(2)),
            result("toDuration('PT1M30S')", Duration.ofSeconds(90)),
            result("toDuration(500) < duration('1s')", true),
            result("toInstant(1000)", Instant.ofEpochSecond(1)),
            result("toInstant('2026-01-31T10:15:30+01:00')", Instant.parse("2026-01-31T09:15:30Z")),
            result("toInstant('2026-01-31T10:15:30')", Instant.parse("2026-01-31T10:15:30Z")),
            result("toInstant('2026-01-31')", Instant.parse("2026-01-31T00:00:00Z")),
            result("toInstant(input)", Instant.parse("2026-01-31T00:00:00Z"), LocalDate.of(2026, 1, 31)),
            result("toBytes('é')", "é".toByteArray().toList()),
            result("toBytes('é', 'ISO-8859-1')", listOf(0xE9.toByte())),
            result(
                "map([input, 'a', 1, 1.5, true, toBytes('a'), duration('1s'), now(), [], {}, toDecimal(1)], x, type(x))",
                listOf("null", "string", "int", "double", "bool", "bytes", "duration", "instant", "list", "map", "decimal")
            ),
            result("type(input)", "object", Samples.order),
            // Null and defaults.
            result("isNull(input)", true),
            result("isNull(1)", false),
            result("coalesce(input, input, 'c', 'd')", "c"),
            result("default(input, 'none')", "none"),
            result("default('a', 'none')", "a"),
            result("get(input, 'sku')", "SKU-1", Samples.order),
            result("get(input, 'response.body.tags[-1]')", "b", Samples.httpResult),
            result("get(input, 'response.missing.tags[5]')", null, Samples.httpResult),
            result("get(input, 'a[3].b', 0)", 0L, mapOf("a" to listOf(1))),
            result("get(input, \"['a.b'].c\")", 1L, mapOf("a.b" to mapOf("c" to 1))),
            result("get(input, 'a')", null, mapOf("a" to null)),
            // Texts.
            result("lowercase('SKU')", "sku"),
            result("uppercase('eur')", "EUR"),
            result("capitalize('order')", "Order"),
            result("trim(' a ')", "a"),
            result("length('abc')", 3L),
            result("length(1234)", 4L),
            result("substring('abcd', 1)", "bcd"),
            result("substring('abcd', 1, 3)", "bc"),
            result("indexOf('abc', 'c')", 2L),
            result("indexOf('abc', 'd')", -1L),
            result("contains('abc', 'b')", true),
            result("contains(input, 2.0)", true, listOf(1, 2)),
            result("contains(input, 'b')", false, listOf("a", null)),
            result("contains({'a': 1}, 'a')", true),
            result("'abc'.contains('b')", true),
            result("startsWith('abc', 'ab')", true),
            result("endsWith('abc', 'ab')", false),
            result("replace('a.b.c', '.', '-')", "a-b-c"),
            result("replaceRegex('a1b22', '([0-9]+)', '<$1>')", "a<1>b<22>"),
            result("matches('SKU-1', '[0-9]$')", true),
            result("matches('SKU-1', '^[0-9]')", false),
            result("split('a,b', ',')", listOf("a", "b")),
            result("join([1, 'b'], '-')", "1-b"),
            result("padLeft(7, 3, '0')", "007"),
            result("padRight('a', 3, '.')", "a.."),
            result("repeat('ab', 2)", "abab"),
            result("format('%s: %.2f %d%%', 'total', 1.5, 10)", "total: 1.50 10%"),
            result("format('%s', input)", "null"),
            // Encoding.
            result("base64('user:pass')", "dXNlcjpwYXNz"),
            result("toString(base64Decode('YWJj'))", "abc"),
            result("hex('abc')", "616263"),
            result("hexDecode('61ff')", listOf(0x61.toByte(), 0xFF.toByte())),
            result("urlEncode('a b&c+d')", "a%20b%26c%2Bd"),
            result("urlDecode('a%20b%26c')", "a b&c"),
            result("md5('abc')", "900150983cd24fb0d6963f7d28e17f72"),
            result("sha1('abc')", "a9993e364706816aba3e25717850c26c9cd0d89d"),
            result("sha256('abc')", "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad"),
            // Vector of RFC 4231.
            result(
                "hmacSha256('Jefe', 'what do ya want for nothing?')",
                "5bdcc146bf60754e6a042426089575c75a003f089d2739839dec58b964ec3843"
            ),
            result("hash('123456789')", 0xCBF43926L),
            // JSON.
            result("toJson({'id': 1, 'at': timestamp('2026-01-01T00:00:00Z')})", """{"id":1,"at":"2026-01-01T00:00:00Z"}"""),
            result("toJson(input)", "null"),
            result("fromJson('{\"a\": [{\"b\": 2}]}').a[0].b", 2L),
            result("jsonPath('{\"a\": [{\"b\": 1}, {\"b\": 2}, {}]}', '$.a[*].b')", listOf(1L, 2L)),
            result("jsonPath(input, '$.tags[0]')", "a", Samples.order),
            result("jsonPath('[1, 2]', '$[-1]')", 2L),
            // Collections.
            result("size(input)", 2L, listOf(1, 2)),
            result("size({'a': 1})", 1L),
            result("size('abc')", 3L),
            result("isEmpty(input)", true),
            result("isEmpty([])", true),
            result("isEmpty('a')", false),
            result("first(input)", 1L, listOf(1, 2)),
            result("get(first([input]), 'sku')", "SKU-1", Samples.order),
            result("get([input], '[*].sku')", listOf("SKU-1"), Samples.order),
            result("first([])", null),
            result("last([1, 2])", 2L),
            result("at([1, 2], 1)", 2L),
            result("at([1, 2], 5)", null),
            result("keys({'a': 1})", listOf("a")),
            result("values({'a': 1})", listOf(1L)),
            result("sort([3, 1.5, 2])", listOf(1.5, 2L, 3L)),
            result("sort(input)", listOf("a", "b", null), listOf("b", null, "a")),
            result("distinct(input)", listOf(1L, 2L), listOf(1, 1L, 2)),
            result("flatten([[1], [2, [3]], 4])", listOf(1L, 2L, listOf(3L), 4L)),
            result("range(0, 3)", listOf(0L, 1L, 2L)),
            result("range(3, 0)", emptyList<Any>()),
            result("sum(input)", 3L, listOf(1, null, 2)),
            result("sum([1, 0.5])", 1.5),
            result("sum([1, toDecimal('0.10')])", BigDecimal("1.10")),
            result("sum([])", 0L),
            result("avg([1, 2])", 1.5),
            result("avg([])", null),
            result("map([1, 2], x, x * 2)", listOf(2L, 4L)),
            result("filter([1, 2], x, x > 1)", listOf(2L)),
            result("all([1, 2], x, x > 1)", false),
            result("exists([1, 2], x, x > 1)", true),
            result("count([1, 2], x, x > 1)", 1L),
            // Maths.
            result("abs(-1.5)", 1.5),
            result("abs(-2)", 2L),
            result("min(3, 1.5, 2)", 1.5),
            result("min([])", null),
            result("max(input)", "b", listOf("a", "b")),
            result("max(duration('1s'), duration('1m'))", Duration.ofMinutes(1)),
            result("round(2.5)", 3L),
            result("round(2.345, 2)", 2.35),
            result("floor(-2.5)", -3L),
            result("ceil(2.1)", 3L),
            result("pow(2, 10)", 1024.0),
            // Time.
            result("toMillis('1.5s')", 1500L),
            result("toMillis(timestamp('1970-01-01T00:00:01Z'))", 1000L),
            result("formatDate('2026-01-31T23:30:00Z', 'yyyy-MM-dd HH:mm')", "2026-01-31 23:30"),
            result("formatDate('2026-01-31T23:30:00Z', 'd MMMM yyyy', 'Europe/Paris')", "1 February 2026"),
            result("parseDate('31/12/2026', 'dd/MM/yyyy')", Instant.parse("2026-12-31T00:00:00Z")),
            result("parseDate('31/12/2026 10:00', 'dd/MM/yyyy HH:mm', 'Europe/Paris')", Instant.parse("2026-12-31T09:00:00Z")),
            result("plus('2026-01-01', '5m')", Instant.parse("2026-01-01T00:05:00Z")),
            result("minus('2026-01-01', duration('1h'))", Instant.parse("2025-12-31T23:00:00Z"))
        )
    }
}
