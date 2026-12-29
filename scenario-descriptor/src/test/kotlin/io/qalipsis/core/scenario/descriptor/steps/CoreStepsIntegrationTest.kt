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
import io.qalipsis.core.scenario.descriptor.TestCampaignReportCapture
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
        TestCampaignReportCapture.reports.clear()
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
        // The report tells why the campaign failed, when it was not expected to.
        assertThat(exitCode, "exit code of the campaign with the reports ${TestCampaignReportCapture.reports}")
            .isEqualTo(expectedExitCode)
        val outputs = TestCaptureBinder.captured.groupBy({ it.substringBefore(':') }, { it.substringAfter(':') })
        val actual = cases.associate { case ->
            case.name to listOf("yaml", "kotlin").map { outputs["$it-${case.name}"].orEmpty().sorted() }
        }
        assertThat(actual).isEqualTo(cases.associate { case -> case.name to List(2) { case.outputs!!.sorted() } })
    }

    @Test
    @Timeout(60)
    internal fun `should fail the campaign when the expectation on a rate is not satisfied`() {
        // given
        val file = File(directory, "rate.yaml")
        file.writeText(
            """
            qalipsis: 1
            scenario: { name: unsatisfied-rate }
            load:
            - returns: 2
            - rate:
                name: r
                value: { observedDelta: 1, totalDelta: 2 }
                shouldSatisfy: [ { statistic: current, isGreaterThanOrEqual: 0.6 } ]
            """.trimIndent()
        )

        // when
        val exitCode = QalipsisTestRunner.withScenarios("unsatisfied-rate").execute("-f", file.absolutePath)

        // then
        assertThat(exitCode).isEqualTo(FAILED_CAMPAIGN_EXIT_CODE)
    }

    @Test
    @Timeout(30)
    internal fun `should refuse a singleton after a step under load instead of blocking the campaign`() {
        // given
        val file = File(directory, "singleton.yaml")
        file.writeText(
            """
            qalipsis: 1
            scenario: { name: misplaced-singleton }
            load:
            - returns: 1
            - singletonPipe:
            - test.capture: misplaced-singleton
            """.trimIndent()
        )

        // when
        val exitCode = QalipsisTestRunner.withScenarios("misplaced-singleton").execute("-f", file.absolutePath)

        // then
        assertThat(exitCode).isEqualTo(INVALID_SCENARIO_EXIT_CODE)
    }

    private companion object {

        /**
         * Exit code of a campaign executed until its end, but having a failed step or not satisfying an expectation.
         */
        const val FAILED_CAMPAIGN_EXIT_CODE = 201

        /**
         * Exit code when a scenario cannot be converted.
         */
        const val INVALID_SCENARIO_EXIT_CODE = 103
    }
}
