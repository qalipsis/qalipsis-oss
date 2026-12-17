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
import io.qalipsis.core.scenario.descriptor.TestCaptureBinder
import io.qalipsis.runtime.test.QalipsisTestRunner
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.Timeout
import org.junit.jupiter.api.io.TempDir
import java.io.File

/**
 * Executes the same steps written in YAML and in Kotlin, and compares their outputs.
 */
internal class CoreStepsIntegrationTest {

    @TempDir
    lateinit var directory: File

    @BeforeEach
    @AfterEach
    internal fun clear() {
        TestCaptureBinder.captured.clear()
    }

    @Test
    @Timeout(60)
    internal fun `should have the same outputs in YAML and in Kotlin`() {
        shouldHaveExpectedOutputs(STEP_CASES.filter { it.outputs != null && !it.failing }, 0)
    }

    @Test
    @Timeout(60)
    internal fun `should have the same outputs in YAML and in Kotlin after a failed step`() {
        shouldHaveExpectedOutputs(STEP_CASES.filter { it.outputs != null && it.failing }, FAILED_CAMPAIGN_EXIT_CODE)
    }

    /**
     * Executes [cases] in a unique campaign, to start the runtime only once.
     */
    private fun shouldHaveExpectedOutputs(cases: List<StepCase>, expectedExitCode: Int) {
        // given
        val file = File(directory, "cases.yaml")
        file.writeText(cases.joinToString("\n---\n") { case ->
            "qalipsis: 1\nscenario: { name: yaml-${case.name} }\nload:\n${case.yaml.trimIndent().trim('\n')}\n" +
                    "- test.capture: yaml-${case.name}\nbackground: ${case.background}"
        })

        // when
        val exitCode = QalipsisTestRunner.withScenarios(*cases.flatMap { listOf("yaml-${it.name}", "kotlin-${it.name}") }.toTypedArray())
            .withConfiguration(
                "${KotlinCasesLoaderProvider.ENABLED}=true",
                // A campaign accepts only a few scenarios by default.
                "campaign.configuration.validation.max-scenarios-count=${cases.size * 2}"
            )
            .execute("-f", file.absolutePath)

        // then
        assertThat(exitCode).isEqualTo(expectedExitCode)
        val outputs = TestCaptureBinder.captured.groupBy({ it.substringBefore(':') }, { it.substringAfter(':') })
        val actual = cases.associate { case ->
            case.name to listOf("yaml", "kotlin").map { outputs["$it-${case.name}"].orEmpty().sorted() }
        }
        assertThat(actual).isEqualTo(cases.associate { case -> case.name to List(2) { case.outputs!!.sorted() } })
    }

    private companion object {

        /**
         * Exit code of a campaign executed until its end, but having a failed step.
         */
        const val FAILED_CAMPAIGN_EXIT_CODE = 201
    }
}
