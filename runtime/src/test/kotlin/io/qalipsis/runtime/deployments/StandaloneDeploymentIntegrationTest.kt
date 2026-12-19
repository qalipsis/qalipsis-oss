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

package io.qalipsis.runtime.deployments

import assertk.assertThat
import assertk.assertions.any
import assertk.assertions.startsWith
import io.qalipsis.core.postgres.PostgresRuntimeConfiguration
import io.qalipsis.core.postgres.PostgresRuntimeConfiguration.testProperties
import io.qalipsis.runtime.Qalipsis
import io.qalipsis.runtime.bootstrap.QalipsisBootstrap
import org.junit.jupiter.api.Assertions
import org.junit.jupiter.api.RepeatedTest
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.Timeout
import org.testcontainers.junit.jupiter.Container
import org.testcontainers.junit.jupiter.Testcontainers
import java.time.Duration
import java.time.Instant

/**
 * Test class to validate the execution of QALIPSIS as a standalone application.
 *
 * @author Eric Jessé
 */
@Timeout(60)
@Testcontainers(parallel = true)
internal class StandaloneDeploymentIntegrationTest : AbstractDeploymentIntegrationTest() {

    @Test
    internal fun `should create a process to display the help and leave`() {
        // given
        val qalipsisProcess = jvmProcessUtils.startNewJavaProcess(
            Qalipsis::class,
            arguments = arrayOf("-h")
        )

        // when
        qalipsisProcess.await(Duration.ofSeconds(10))

        // then
        assertThat(qalipsisProcess.outputLines).any {
            it.startsWith("Usage: qalipsis [")
        }
    }

    @Test
    internal fun `should start standalone and execute the scenario`() {
        val exitCode = QalipsisBootstrap().start(
            arrayOf(
                "--autostart",
                "-s", "deployment-test",
                "-c", "report.export.console-live.enabled=false",
                "-c", "report.export.console.enabled=true",
                "-c", "report.export.console.folder=build/test-results/standalone-deployment",
                "-c", "report.export.junit.enabled=true",
                "-c", "report.export.junit.folder=build/test-results/standalone-deployment",
                "-c", "report.export.html.enabled=true",
                "-c", "report.export.html.folder=build/test-results/standalone-deployment",
                "-c", "logging.level.io.qalipsis.core.factory.orchestration=DEBUG",
                "-c", "logging.level.io.qalipsis.core.factory.orchestration.directives.listeners=TRACE",
                "-c", "logging.level.io.qalipsis.core.head.campaign=TRACE",
                "-c", "logging.level.io.qalipsis.core.factory.init.FactoryInitializerImpl=TRACE"
            )
        )
        Assertions.assertEquals(0, exitCode)
    }

    @Test
    internal fun `should start standalone and execute the steps of all the DAGs off load`() {
        DeploymentTestScenario.recordsInSplitBranchOffLoad.set(0)
        DeploymentTestScenario.recordsAfterSplitOffLoad.set(0)

        val exitCode = QalipsisBootstrap().start(
            arrayOf(
                "--autostart",
                "-s", "deployment-test-with-split-off-load",
                "-c", "report.export.console-live.enabled=false",
                "-c", "report.export.console.enabled=true",
                "-c", "logging.level.io.qalipsis.core.factory.orchestration=DEBUG"
            )
        )

        Assertions.assertEquals(0, exitCode)
        Assertions.assertEquals(1, DeploymentTestScenario.recordsInSplitBranchOffLoad.get())
        Assertions.assertEquals(1, DeploymentTestScenario.recordsAfterSplitOffLoad.get())
    }

    @RepeatedTest(2)
    internal fun `should create a process to start standalone in persistent mode and execute the scenario`() {
        // given
        val before = Instant.now()
        val qalipsisProcess = jvmProcessUtils.startNewJavaProcess(
            Qalipsis::class,
            arguments = arrayOf(
                "--autostart",
                "--persistent",
                "-s", "deployment-test",
                "-c", "report.export.console-live.enabled=false",
                "-c", "report.export.console.enabled=true",
                "-c", "report.export.console.folder=build/test-results/standalone-deployment",
                "-c", "report.export.junit.enabled=true",
                "-c", "report.export.junit.folder=build/test-results/standalone-deployment",
                "-c", "report.export.html.enabled=true",
                "-c", "report.export.html.folder=build/test-results/standalone-deployment",
                "-c", "logging.level.io.qalipsis.core.factory.orchestration=DEBUG",
                "-c", "logging.level.io.qalipsis.core.factory.orchestration.directives.listeners=TRACE",
                "-c", "logging.level.io.qalipsis.core.head.campaign=TRACE",
                "-c", "logging.level.io.qalipsis.core.factory.init.FactoryInitializerImpl=TRACE"
            ) + PGSQL_CONTAINER.testProperties().flatMap { (key, value) ->
                listOf("-c", "$key=$value")
            }.toTypedArray(),
            jvmOptions = arrayOf("-Xmx256m")
        )
        qalipsisProcess.await(Duration.ofSeconds(30))
        val after = Instant.now()

        // then
        assertSuccessfulExecution(qalipsisProcess, before, after)
    }

    @Test
    internal fun `should start standalone and execute the scenario with failures`() {
        val exitCode = QalipsisBootstrap().start(
            arrayOf(
                "--autostart",
                "-s", "deployment-test-with-failures",
                "-c", "report.export.console-live.enabled=false",
                "-c", "report.export.console.folder=build/test-results/standalone-deployment",
                "-c", "report.export.junit.enabled=true",
                "-c", "report.export.junit.folder=build/test-results/standalone-deployment",
                "-c", "report.export.html.enabled=true",
                "-c", "report.export.html.folder=build/test-results/standalone-deployment",
            )
        )
        Assertions.assertEquals(201, exitCode)
    }

    @Test
    internal fun `should create a process to start standalone and execute the scenario`() {
        // given
        val before = Instant.now()
        val qalipsisProcess = jvmProcessUtils.startNewJavaProcess(
            Qalipsis::class,
            arguments = arrayOf(
                "--autostart",
                "-s", "deployment-test",
                "-c", "report.export.console-live.enabled=false",
                "-c", "report.export.console.enabled=true",
                "-c", "report.export.junit.enabled=true",
                "-c", "report.export.junit.folder=build/test-results/standalone-deployment",
                "-c", "report.export.html.enabled=true",
                "-c", "report.export.html.folder=build/test-results/standalone-deployment",
                "-c", "report.export.html.enabled=true",
                "-c", "report.export.html.folder=build/test-results/standalone-deployment",
                "-c", "report.export.console.folder=build/test-results/standalone-deployment",
                "-c", "logging.level.io.qalipsis.core.factory.orchestration=DEBUG",
                "-c", "logging.level.io.qalipsis.core.factory.orchestration.directives.listeners=TRACE",
                "-c", "logging.level.io.qalipsis.core.head.campaign=TRACE",
                "-c", "logging.level.io.qalipsis.core.factory.init.FactoryInitializerImpl=TRACE"
            ),
            jvmOptions = arrayOf("-Xmx256m")
        )
        qalipsisProcess.await(Duration.ofSeconds(30))
        val after = Instant.now()

        // then
        assertSuccessfulExecution(qalipsisProcess, before, after)
    }

    companion object {


        @JvmStatic
        @Container
        val PGSQL_CONTAINER = PostgresRuntimeConfiguration.createContainer()
    }

}