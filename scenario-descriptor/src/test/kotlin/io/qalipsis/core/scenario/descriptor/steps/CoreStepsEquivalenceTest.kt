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
package io.qalipsis.core.scenario.descriptor.steps

import assertk.assertThat
import assertk.assertions.isEqualTo
import io.qalipsis.api.scenario.ConfiguredScenarioSpecification
import io.qalipsis.api.scenario.ScenarioSpecification
import io.qalipsis.api.scenario.StepSpecificationRegistry
import io.qalipsis.api.steps.StepSpecification
import io.qalipsis.core.scenario.descriptor.TestAssembler
import org.junit.jupiter.api.AfterAll
import org.junit.jupiter.api.BeforeAll
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.MethodSource
import java.lang.reflect.Modifier

/**
 * Compares the specifications created from YAML with the ones of the same steps in Kotlin.
 */
internal class CoreStepsEquivalenceTest {

    @ParameterizedTest
    @MethodSource("cases")
    internal fun `should create the same specifications in YAML and in Kotlin`(case: StepCase) {
        val fromYaml = assembler.assemble(load = case.yaml, background = case.background)
        val fromKotlin = assembler.create { scenario ->
            case.kotlin(scenario.start(), scenario as ScenarioSpecification)
        }

        assertThat(describe(fromYaml)).isEqualTo(describe(fromKotlin))
    }

    /**
     * Describes the whole tree of steps as a text, so that a difference between two scenarios is readable in the failure.
     */
    private fun describe(scenario: ConfiguredScenarioSpecification): String = buildString {
        appendLine("under load: ${scenario.dagsUnderLoad.sorted()}")
        scenario.rootSteps.forEach { append(it, 0) }
        // The generated names are replaced by their order of appearance.
        GENERATED_NAME.findAll(this).map { it.value }.distinct().toList().forEachIndexed { index, name ->
            replace(0, length, toString().replace(name, "generated-$index"))
        }
    }

    /**
     * Appends the step and, recursively, the next ones with an additional level of indentation.
     */
    private fun StringBuilder.append(step: StepSpecification<*, *, *>, depth: Int) {
        appendLine("${"  ".repeat(depth)}- ${describe(step)}")
        step.nextSteps.forEach { append(it, depth + 1) }
    }

    /**
     * Describes the type and all the fields of the value, except the functions, which cannot be compared.
     */
    private fun describe(value: Any?): String = when {
        value is Function<*> -> "function"
        value is Map<*, *> -> value.entries.joinToString(prefix = "{", postfix = "}") { "${it.key}=${describe(it.value)}" }
        value is Collection<*> -> value.joinToString(prefix = "[", postfix = "]", transform = ::describe)
        value != null && value !is Enum<*> && value.javaClass.name.startsWith("io.qalipsis.") ->
            fieldsOf(value.javaClass).joinToString(prefix = "${value.javaClass.simpleName}(", postfix = ")") { field ->
                field.trySetAccessible()
                "${field.name}=${describe(field.get(value))}"
            }

        else -> value.toString()
    }

    /**
     * Returns the fields to compare, including the inherited ones. The next steps are described on their own, and the references to
     * the scenario would make the description infinite.
     */
    private fun fieldsOf(type: Class<*>) = generateSequence(type) { it.superclass }.flatMap { it.declaredFields.asSequence() }
        .filterNot {
            Modifier.isStatic(it.modifiers) || it.name == "nextSteps" || it.name == "tagsSet"
                    || StepSpecificationRegistry::class.java.isAssignableFrom(it.type)
        }

    companion object {

        private val GENERATED_NAME = Regex("\\bc[a-z0-9]{24}\\b|__c[a-z0-9]{24}\\b")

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

        /**
         * Provides the cases shared with [CoreStepsIntegrationTest].
         */
        @JvmStatic
        fun cases() = STEP_CASES
    }
}
