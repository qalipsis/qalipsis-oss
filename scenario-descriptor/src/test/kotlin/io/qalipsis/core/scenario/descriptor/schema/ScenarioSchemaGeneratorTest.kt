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

package io.qalipsis.core.scenario.descriptor.schema

import assertk.all
import assertk.assertThat
import assertk.assertions.contains
import assertk.assertions.doesNotContain
import assertk.assertions.isEmpty
import assertk.assertions.isNotEmpty
import com.fasterxml.jackson.databind.JsonNode
import com.fasterxml.jackson.dataformat.yaml.YAMLMapper
import com.networknt.schema.JsonSchema
import com.networknt.schema.JsonSchemaFactory
import com.networknt.schema.SpecVersion
import io.micronaut.context.ApplicationContext
import io.qalipsis.core.scenario.ScenarioSchemaProvider
import io.qalipsis.core.scenario.descriptor.steps.STEP_CASES
import io.qalipsis.core.scenario.descriptor.steps.StepCase
import org.junit.jupiter.api.AfterAll
import org.junit.jupiter.api.BeforeAll
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.TestInstance
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.MethodSource
import org.junit.jupiter.params.provider.ValueSource

@TestInstance(TestInstance.Lifecycle.PER_CLASS)
internal class ScenarioSchemaGeneratorTest {

    private lateinit var context: ApplicationContext

    private lateinit var schemaText: String

    private lateinit var schema: JsonSchema

    @BeforeAll
    internal fun start() {
        context = ApplicationContext.run(mapOf("scenario.target.url" to SECRET_LOOKING_VALUE))
        schemaText = context.getBean(ScenarioSchemaProvider::class.java).schema()
        schema = JsonSchemaFactory.getInstance(SpecVersion.VersionFlag.V202012).getSchema(schemaText)
    }

    @AfterAll
    internal fun close() {
        context.close()
    }

    @ParameterizedTest
    @MethodSource("cases")
    internal fun `should accept the examples of the core steps`(case: StepCase) {
        assertThat(errorsOf(document(case.yaml, case.background))).isEmpty()
    }

    @Test
    internal fun `should accept the scenario files`() {
        val files = listOf("scenarios/declarative.yaml", "scenarios/sub/declarative.json").flatMap { path ->
            YAML.readerFor(JsonNode::class.java).readValues<JsonNode>(javaClass.classLoader.getResource(path)).readAll()
        }

        assertThat(schema.validate(files[0])).isEmpty()
        assertThat(schema.validate(files[2])).isEmpty()
        // The second document of the YAML file uses an unknown step.
        assertThat(schema.validate(files[1])).isNotEmpty()
    }

    @Test
    internal fun `should accept the scenario-level configuration`() {
        val document = """
            qalipsis: 1
            expressionLanguage: cel
            scenario:
              name: checkout
              description: Checkout of the shop
              version: 1.10
              minionsCount: 20
              retry: { backoff: { retries: 2, delay: 1s } }
              profile:
                stages:
                  completion: hard
                  stages:
                    - { minionsPercentage: 100, rampUp: 10s, total: 1m }
              configuration:
                target.url: http://localhost:8080
                users: { type: integer, default: 3, description: Number of users }
                token: { secret: true }
              defaults:
                test: { url: http://localhost }
            load:
              - test.source: 1s
              - map:
                  expression: input + '!'
                  name: exclaim
                  timeout: 5s
                  retry: none
                  iterate: { times: 2, period: 10ms }
                  tags: { zone: eu }
              - test.capture: '{{ input }}'
            background:
              - returns: 1
              - [ returns: 2, test.capture: background ]
        """.trimIndent()

        assertThat(errorsOf(document)).isEmpty()
    }

    @ParameterizedTest
    @ValueSource(
        strings = [
            "load:\n  - unknown: 1",
            "load:\n  - returns: 1\n  - map: { expression: input, unknown: 1 }",
            "load:\n  - returns: 1\n    map: input",
            "load:\n  - returns: 1\n  - collect: { timeout: 1s, unknown: 1 }",
            "load:\n  - returns: 1\n  - delay: { duration: 1s, iterate: { period: 1s } }",
            "load:\n  - test.capture: first",
            "load:\n  - returns: 1\n  - test.source:",
            "load:\n  - returns: { value: 1, retry: { linear: { } } }",
            "load:\n  - returns: 1\nunknown: 1",
            "load: []"
        ]
    )
    internal fun `should reject the invalid documents`(load: String) {
        assertThat(errorsOf("qalipsis: 1\nscenario: { name: test }\n$load")).isNotEmpty()
    }

    @Test
    internal fun `should reject an unknown version of the format and an invalid profile`() {
        assertThat(errorsOf("qalipsis: 2\nscenario: { name: test }\nload: [ returns: 1 ]")).isNotEmpty()
        assertThat(errorsOf("qalipsis: 1\nscenario: { name: test, profile: regular }\nload: [ returns: 1 ]")).isNotEmpty()
        assertThat(errorsOf("qalipsis: 1\nscenario: { name: test, profile: immediate }\nload: [ returns: 1 ]")).isEmpty()
    }

    @Test
    internal fun `should describe the steps and their options without any configuration value`() {
        assertThat(schemaText).all {
            contains("\"https://json-schema.org/draft/2020-12/schema\"")
            contains("\"options.test.capture\"")
            contains("Text to capture")
            doesNotContain(SECRET_LOOKING_VALUE)
        }
        assertThat(errorsOf("qalipsis: 1").joinToString { it.message }).contains("scenario")
    }

    private fun errorsOf(document: String) = schema.validate(YAML.readTree(document))

    /**
     * Creates the document as the binding tests do, see [io.qalipsis.core.scenario.descriptor.TestAssembler].
     */
    private fun document(load: String, background: String) =
        "qalipsis: 1\nscenario:\n  { name: test }\nload:\n${load.trimIndent().trim('\n')}\nbackground: $background"

    private fun cases() = STEP_CASES

    private companion object {

        const val SECRET_LOOKING_VALUE = "http://configuration-value.internal"

        val YAML = YAMLMapper()
    }
}
