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
import assertk.assertions.isEqualTo
import assertk.assertions.isFalse
import assertk.assertions.isNotNull
import assertk.assertions.isNull
import assertk.assertions.isTrue
import assertk.assertions.prop
import io.qalipsis.api.scenario.descriptor.configuration.ScenarioConfiguration
import io.qalipsis.api.scenario.descriptor.configuration.Secret
import io.qalipsis.api.scenario.descriptor.expression.EvaluationScope
import io.qalipsis.api.scenario.descriptor.expression.Expression
import io.qalipsis.api.scenario.descriptor.expression.ExpressionCompilationException
import io.qalipsis.api.scenario.descriptor.expression.ExpressionEvaluationException
import io.qalipsis.core.redaction.SecretRedactor
import io.qalipsis.core.scenario.descriptor.expression.TemplateCompiler
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.Arguments
import org.junit.jupiter.params.provider.CsvSource
import org.junit.jupiter.params.provider.MethodSource
import java.time.Duration

internal class ConfigurationInlinerTest {

    private val engine = CelExpressionEngine()

    private val configuration = object : ScenarioConfiguration {

        private val properties = mapOf(
            "target.url" to "http://localhost", "load.minions" to "20", "debug" to "TRUE", "typed" to 5L,
            "pause" to Duration.ofMillis(1500)
        )

        override fun property(key: String): Any? {
            require(key != "broken") { "The value of 'broken' is not valid" }
            return properties[key]
        }

        override fun secret(key: String) = Secret(SECRET).takeIf { key == "db.password" }

        override fun environmentVariable(name: String) = "/home/me".takeIf { name == "HOME" }
    }

    @AfterEach
    internal fun tearDown() {
        SecretRedactor.clear()
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("constants")
    internal fun `should evaluate the constant expressions once`(source: String, expected: Any?) {
        assertThat(compile(source)).all {
            prop(Expression<Any?>::isConstant).isTrue()
            prop(Expression<Any?>::isSecret).isFalse()
            transform { it.evaluate(EvaluationScope("ignored")) }.isEqualTo(expected)
        }
    }

    @ParameterizedTest(name = "{0}")
    @CsvSource(
        delimiter = '|', value = [
            "config.target.url + input                            | http://localhost/a",
            "map(['x'], i, config('target.url') + input)[0]       | http://localhost/a",
            "{'k': [config.target.url + input]}['k'][0]           | http://localhost/a",
            "(true ? config.target.url : '') + input              | http://localhost/a",
            "config('missing', input)                             | /a"
        ]
    )
    internal fun `should read the configuration in the runtime expressions`(source: String, expected: String) {
        assertThat(compile(source)).all {
            prop(Expression<Any?>::isConstant).isFalse()
            transform { it.evaluate(EvaluationScope("/a")) }.isEqualTo(expected)
        }
    }

    @ParameterizedTest(name = "{0}")
    @CsvSource(
        delimiter = '|', quoteCharacter = '`', value = [
            "config('missing')             | 7  | The configuration property 'missing' is not set",
            "input + config.missing.key    | 23 | The configuration property 'missing.key' is not set",
            "input + secret('missing')     | 15 | The secret 'missing' does not exist",
            "env('MISSING')                | 4  | The environment variable 'MISSING' is not set",
            "config('broken')              | 7  | The value of 'broken' is not valid",
            "config('target.url', 1)       | 7  | The value of 'target.url' does not have the same type as its default value",
            "config(input)                 | 8  | The first argument of 'config' has to be a text between quotes",
            "config()                      | 7  | The function 'config' expects 1 to 2 arguments, but got 0",
            "secret('a', 'b')              | 7  | The function 'secret' expects 1 argument(s), but got 2",
            "config                        | 1  | The key of the configuration property is missing, for example: config.target.url"
        ]
    )
    internal fun `should locate the errors at compilation`(source: String, column: Int, message: String) {
        assertThat(assertThrows<ExpressionCompilationException> { compile(source) }).all {
            prop(ExpressionCompilationException::message).isEqualTo(message)
            prop(ExpressionCompilationException::column).isEqualTo(column)
        }
    }

    @Test
    internal fun `should fail at compilation when a constant expression cannot be evaluated`() {
        assertThrows<ExpressionCompilationException> { compile("toInt(config.target.url)") }
    }

    @Test
    internal fun `should consider as secret the values computed from a secret`() {
        listOf(
            "secret('db.password')", "'Bearer ' + secret('db.password')", "base64(secret('db.password'))",
            "input + secret('db.password')", "map([1], i, secret('db.password'))"
        ).forEach { assertThat(compile(it).isSecret, it).isTrue() }

        assertThat(compile("secret('db.password')").evaluate(EvaluationScope(null))).isEqualTo(SECRET)
    }

    @Test
    internal fun `should consider as secret the templates using a secret`() {
        val templates = TemplateCompiler(engine, configuration)

        assertThat(templates.compile("Basic {{ base64('me:' + secret('db.password')) }}")).all {
            prop(Expression<Any?>::isConstant).isTrue()
            prop(Expression<Any?>::isSecret).isTrue()
            transform { it.evaluate(EvaluationScope(null)) }.isEqualTo("Basic bWU6cEBzc3cwcmQ=")
        }
        // The encoded secret is masked as well, with or without its prefix.
        assertThat(SecretRedactor.redact("header=bWU6cEBzc3cwcmQ=")).isEqualTo("header=******")
        assertThat(templates.compile("{{ input }} {{ secret('db.password') }}")).all {
            prop(Expression<Any?>::isConstant).isFalse()
            prop(Expression<Any?>::isSecret).isTrue()
        }
        assertThat(templates.compile("{{ config.target.url }}/orders")).all {
            prop(Expression<Any?>::isConstant).isTrue()
            prop(Expression<Any?>::isSecret).isFalse()
        }
        assertThat(templates.compile("{{ '{{' }}").evaluate(EvaluationScope(null))).isEqualTo("{{")
    }

    @Test
    internal fun `should not reveal the secret in the errors`() {
        val atLoad = assertThrows<ExpressionCompilationException> { compile("toInt(secret('db.password'))") }
        assertThat(atLoad.message).isNotNull().doesNotContain(SECRET)

        val atRuntime = assertThrows<ExpressionEvaluationException> {
            compile("toInt(input + secret('db.password'))").evaluate(EvaluationScope("a"))
        }
        assertThat(atRuntime).all {
            prop(ExpressionEvaluationException::message).isNotNull().doesNotContain(SECRET)
            prop(ExpressionEvaluationException::cause).isNull()
        }

        val typeMismatch = assertThrows<ExpressionCompilationException> { compile("1 + secret('db.password')") }
        assertThat(typeMismatch.message).isNotNull().doesNotContain(SECRET)
    }

    /**
     * Compiles an expression as the one of a step, with the variable `input` and the configuration of the scenario.
     */
    private fun compile(source: String) = engine.compile(source, setOf(EvaluationScope.INPUT), configuration)

    private companion object {

        const val SECRET = "p@ssw0rd"

        /**
         * Provides the expression and the expected value, known when the scenario is loaded.
         */
        @JvmStatic
        fun constants(): List<Arguments> = listOf(
            Arguments.of("1000 * 60", 60_000L),
            Arguments.of("config('target.url')", "http://localhost"),
            Arguments.of("config.target.url + '/orders'", "http://localhost/orders"),
            Arguments.of("config('load.minions')", "20"),
            Arguments.of("config('load.minions', 100)", 20L),
            Arguments.of("config('load.minions', 1.5)", 20.0),
            Arguments.of("config('debug', false)", true),
            Arguments.of("config('missing', 100)", 100L),
            Arguments.of("config('missing', config('target.url'))", "http://localhost"),
            Arguments.of("config.typed * 2", 10L),
            Arguments.of("config.pause", Duration.ofMillis(1500)),
            Arguments.of("has(config.target.url)", true),
            Arguments.of("has(config.target.missing)", false),
            Arguments.of("env('HOME')", "/home/me"),
            Arguments.of("env('MISSING', '/')", "/"),
            Arguments.of("map([1, 2], i, i * config.typed)", listOf(5L, 10L))
        )
    }
}
