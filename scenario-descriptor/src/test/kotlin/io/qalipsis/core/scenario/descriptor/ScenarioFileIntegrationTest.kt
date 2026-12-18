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

package io.qalipsis.core.scenario.descriptor

import assertk.all
import assertk.assertThat
import assertk.assertions.contains
import assertk.assertions.containsOnly
import assertk.assertions.doesNotContain
import assertk.assertions.isEqualTo
import assertk.assertions.isNotEqualTo
import io.qalipsis.runtime.test.QalipsisTestRunner
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.Timeout
import org.junit.jupiter.api.io.TempDir
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.PrintStream

/**
 * Executes the scenario files given at start-up, outside the classpath.
 */
internal class ScenarioFileIntegrationTest {

    @TempDir
    lateinit var directory: File

    private lateinit var scenarioFile: File

    @BeforeEach
    internal fun setUp() {
        TestCaptureBinder.captured.clear()
        scenarioFile = File(directory, "checkout.yaml").apply {
            writeText(
                """
                qalipsis: 1
                scenario:
                  name: from-file
                  minionsCount: 2
                  profile:
                    regular: { periodMs: 50, minionsCountProLaunch: 2 }
                load:
                  - returns: { value: F }
                  - test.capture: file
                """.trimIndent()
            )
        }
    }

    @Test
    @Timeout(60)
    internal fun `given a scenario file when selecting its scenario then it is executed`() {
        val exitCode = QalipsisTestRunner.withScenarios("from-file").execute("-f", scenarioFile.absolutePath)

        assertThat(exitCode).isEqualTo(0)
        assertThat(TestCaptureBinder.captured).containsOnly("file:F")
    }

    @Test
    @Timeout(60)
    internal fun `given only the scenario files when starting then the scenarios of the classpath are ignored`() {
        // The classpath contains an invalid scenario, which would make the campaign fail.
        val exitCode = QalipsisTestRunner.execute("--scenario-file", directory.absolutePath, "--scenario-file-only")

        assertThat(exitCode).isEqualTo(0)
        assertThat(TestCaptureBinder.captured).containsOnly("file:F")
    }

    @Test
    @Timeout(60)
    internal fun `given valid scenarios when validating then it exits with 0 without running them`() {
        val exitCode = QalipsisTestRunner.execute("-f", scenarioFile.absolutePath, "--scenario-file-only", "--validate")

        assertThat(exitCode).isEqualTo(0)
        assertThat(TestCaptureBinder.captured).containsOnly()
    }

    @Test
    @Timeout(60)
    internal fun `given an invalid scenario when validating then it exits with 1`() {
        val exitCode = QalipsisTestRunner.withScenarios("declarative-invalid").execute("--validate")

        assertThat(exitCode).isEqualTo(1)
    }

    @Test
    @Timeout(60)
    internal fun `given a configuration and secrets when executing then they are used but the secrets are not logged`() {
        val secrets = File(directory, "secrets").apply { mkdir() }
        File(secrets, "token").writeText("s3cr3t-token\n")
        scenarioFile.writeText(
            """
            qalipsis: 1
            scenario:
              name: from-file
              configuration:
                greeting: Hello
                user.name:
                token: { secret: true }
            load:
              - returns: config.greeting + " " + config("user.name")
              - test.capture: "{{ secret('token') }}"
              - test.failure: "Refused: {{ secret('token') }}"
            """.trimIndent()
        )
        val output = ByteArrayOutputStream()
        val console = System.out
        System.setOut(PrintStream(output, true))
        val exitCode = try {
            QalipsisTestRunner.withScenarios("from-file")
                .withConfiguration("user.name=Eve", "scenarios.secrets.directories=${secrets.absolutePath}")
                .execute("-f", scenarioFile.absolutePath)
        } finally {
            System.setOut(console)
        }

        // The value is available for the step.
        assertThat(TestCaptureBinder.captured).containsOnly("s3cr3t-token:Hello Eve")
        assertThat(exitCode).isNotEqualTo(0)
        assertThat(output.toString()).all {
            contains("Refused: ******")
            doesNotContain("s3cr3t-token")
        }
    }

    @Test
    @Timeout(60)
    internal fun `given a collect after a unicast singleton when executing then the batch is full and the campaign completes`() {
        scenarioFile.writeText(
            """
            qalipsis: 1
            scenario:
              name: from-file
              minionsCount: 4
              profile:
                regular: { periodMs: 50, minionsCountProLaunch: 4 }
            load:
              - test.source:
              - collect: { batchSize: 4, timeout: 10s }
              - map: size(input)
              - test.capture: batch
            """.trimIndent()
        )

        val exitCode = QalipsisTestRunner.withScenarios("from-file").execute("-f", scenarioFile.absolutePath)

        assertThat(exitCode).isEqualTo(0)
        assertThat(TestCaptureBinder.captured).containsOnly("batch:4")
    }

    @Test
    @Timeout(60)
    internal fun `given a collect after an inner join when executing then the batch is full and the campaign completes`() {
        scenarioFile.writeText(
            """
            qalipsis: 1
            scenario:
              name: from-file
              minionsCount: 4
              profile:
                regular: { periodMs: 50, minionsCountProLaunch: 4 }
            load:
              - test.source:
              - innerJoin:
                  using: record.value.value
                  on: { steps: [ test.source: ] }
                  having: record.value.value
              - collect: { batchSize: 4, timeout: 10s }
              - map: size(input)
              - test.capture: batch
            """.trimIndent()
        )

        val exitCode = QalipsisTestRunner.withScenarios("from-file").execute("-f", scenarioFile.absolutePath)

        assertThat(exitCode).isEqualTo(0)
        assertThat(TestCaptureBinder.captured).containsOnly("batch:4")
    }

    @Test
    @Timeout(60)
    internal fun `given a missing scenario file when validating or starting then it exits with an error`() {
        val missing = File(directory, "missing.yaml").absolutePath

        assertThat(QalipsisTestRunner.execute("-f", missing, "--validate")).isEqualTo(1)
        assertThat(QalipsisTestRunner.execute("-f", missing)).isNotEqualTo(0)
    }
}
