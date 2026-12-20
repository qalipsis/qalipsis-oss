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

package io.qalipsis.runtime.bootstrap

import assertk.all
import assertk.assertThat
import assertk.assertions.contains
import assertk.assertions.containsAll
import assertk.assertions.isEqualTo
import assertk.assertions.isFalse
import assertk.assertions.isTrue
import io.qalipsis.api.annotations.Scenario
import io.qalipsis.api.scenario.Injector
import io.qalipsis.api.scenario.ScenarioLoader
import io.qalipsis.api.scenario.ScenarioLoaderProvider
import io.qalipsis.api.scenario.scenario
import io.qalipsis.api.steps.blackHole
import io.qalipsis.api.steps.delay
import io.qalipsis.api.steps.onEach
import io.qalipsis.api.steps.pipe
import io.qalipsis.api.steps.returns
import io.qalipsis.api.steps.verify
import io.qalipsis.core.configuration.ExecutionEnvironments.AUTOSTART
import io.qalipsis.core.configuration.ExecutionEnvironments.STANDALONE
import io.qalipsis.core.head.campaign.CampaignAutoStarter
import io.qalipsis.runtime.Qalipsis
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.Timeout
import org.junit.jupiter.api.io.TempDir
import java.io.File
import java.io.ByteArrayOutputStream
import java.io.PrintStream
import java.time.Duration
import java.time.Instant
import java.util.concurrent.TimeUnit

/**
 * @author Eric Jessé
 */
@Timeout(60)
internal class QalipsisBootstrapIntegrationTest {

    private val out = System.out

    @AfterEach
    internal fun tearDown() {
        System.setOut(out)
    }

    @Test
    @Timeout(5)
    internal fun `should display the help`() {
        val output = ByteArrayOutputStream()
        System.setOut(PrintStream(output))
        val qalipsisBootstrap = QalipsisBootstrap()
        val exitCode = qalipsisBootstrap.start(arrayOf("-h"))

        assertEquals(0, exitCode)
        assertThat(output.toString()).all {
            contains("Usage: qalipsis")
            contains("Load test software for monolithic and distributed systems")
        }
    }

    @Test
    @Timeout(5)
    internal fun `should display the version`() {
        val output = ByteArrayOutputStream()
        System.setOut(PrintStream(output))
        val qalipsisBootstrap = QalipsisBootstrap()
        val exitCode = qalipsisBootstrap.start(arrayOf("-V"))

        assertEquals(0, exitCode)
        assertThat(output.toString()).contains("QALIPSIS version ")
    }

    @Test
    @Timeout(30)
    internal fun `should start as default`() {
        val qalipsisBootstrap = QalipsisBootstrap()
        val exitCode = qalipsisBootstrap.start(
            arrayOf(
                "-a",
                "-s", "do-nothing-scenario",
                "-c", "report.export.console-live.enabled=false",
                "-c", "logging.level.io.qalipsis.core.factory.orchestration=DEBUG",
                "-c", "logging.level.io.qalipsis.core.factory.orchestration.directives.listeners=TRACE",
                "-c", "logging.level.io.qalipsis.core.head.campaign=TRACE",
                "-c", "logging.level.io.qalipsis.core.factory.init.FactoryInitializerImpl=TRACE"
            )
        )

        assertEquals(0, exitCode)
        assertTrue(
            qalipsisBootstrap.applicationContext.environment.activeNames.containsAll(
                listOf(STANDALONE, AUTOSTART)
            )
        )
    }

    @Test
    @Timeout(30)
    internal fun `should start with additional environments`() {
        val qalipsisBootstrap = QalipsisBootstrap()
        val exitCode =
            qalipsisBootstrap.start(
                arrayOf(
                    "-a",
                    "-s", "do-nothing-scenario",
                    "-e", "these", "-e", "are", "-e", "my", "-e", "additional", "-e", "environments",
                    "-c", "report.export.console-live.enabled=false",
                    "-c", "logging.level.io.qalipsis.core.factory.orchestration=DEBUG",
                    "-c", "logging.level.io.qalipsis.core.factory.orchestration.directives.listeners=TRACE",
                    "-c", "logging.level.io.qalipsis.core.head.campaign=TRACE",
                    "-c", "logging.level.io.qalipsis.core.factory.init.FactoryInitializerImpl=TRACE",
                    "-c", "logging.level.io.qalipsis.runtime.bootstrap=TRACE"
                )
            )

        assertEquals(0, exitCode)
        assertThat(qalipsisBootstrap.applicationContext.environment.activeNames).containsAll(
            STANDALONE, AUTOSTART, "these", "are", "my", "additional", "environments"
        )
    }

    @Test
    @Timeout(20)
    internal fun `should return an error when the scenario does not exist`() {
        val exitCode = QalipsisBootstrap().start(
            arrayOf(
                "-a",
                "-s",
                "no-scenario",
                "-c",
                "report.export.console-live.enabled=false"
            )
        )

        assertNotEquals(0, exitCode)
    }

    @Test
    @Timeout(20)
    internal fun `should return an error when the scenario fails`() {
        val exitCode = QalipsisBootstrap().start(
            arrayOf(
                "-a",
                "-s",
                "failing-scenario",
                "-c",
                "report.export.console-live.enabled=false"
            )
        )

        assertNotEquals(0, exitCode)
    }

    @Test
    @Timeout(60)
    internal fun `given more scenarios than allowed when running the standalone process then it exits with an error`(
        @TempDir tempDir: File
    ) {
        val (exitCode, output) = runProcess(tempDir, "-a", "-s", "do-nothing-*")

        assertThat(exitCode).isEqualTo(CampaignAutoStarter.EXIT_CODE_START_FAILURE)
        assertThat(output).contains("The count of scenarios in the campaign should not exceed 4")
    }

    @Test
    @Timeout(60)
    internal fun `given a scenario from a provider when selecting it then it is executed`(@TempDir tempDir: File) {
        declareProvider(tempDir, ProvidedScenarios::class.java)

        val (exitCode, output) = runProcess(tempDir, "-a", "-s", "provided-scenario")

        assertThat(output).contains("The provided scenario was executed")
        assertThat(exitCode).isEqualTo(0)
    }

    @Test
    @Timeout(60)
    internal fun `given a scenario name used by a provider and an annotation when starting then it exits with both origins`(
        @TempDir tempDir: File
    ) {
        declareProvider(tempDir, ConflictingScenarios::class.java)

        val (exitCode, output) = runProcess(tempDir, "-a", "-s", "do-nothing-scenario")

        assertThat(output).contains(
            "The scenario do-nothing-scenario is declared several times: " +
                    "io.qalipsis.api.scenariosloader.QalipsisBootstrapIntegrationTest\$\$doNothingScenario, " +
                    "the test file from ${ConflictingScenarios::class.java.name}"
        )
        assertThat(exitCode).isEqualTo(103)
    }

    @Test
    @Timeout(20)
    internal fun `given scenario files for a head when starting then it is rejected`() {
        assertNotEquals(0, QalipsisBootstrap().start(arrayOf("head", "-f", "checkout.yaml")))
        assertNotEquals(0, QalipsisBootstrap().start(arrayOf("head", "--scenario-file-only")))
    }

    @Test
    @Timeout(20)
    internal fun `given the validation out of the standalone mode when starting then it is rejected`() {
        assertNotEquals(0, QalipsisBootstrap().start(arrayOf("factory", "--validate")))
    }

    @Test
    @Timeout(30)
    internal fun `given the option of the scenario schema when starting then the schema is written and the process exits`(
        @TempDir tempDir: File
    ) {
        val schema = File(tempDir, "schemas/scenario-1.json")

        val exitCode = QalipsisBootstrap().start(arrayOf("--scenario-schema", schema.absolutePath))

        assertThat(exitCode).isEqualTo(0)
        assertThat(schema.readText()).contains("\"options.returns\"")
        assertNotEquals(0, QalipsisBootstrap().start(arrayOf("factory", "--scenario-schema", schema.absolutePath)))
    }

    @Test
    @Timeout(30)
    internal fun `given the option of the step types when starting as a factory then the types are printed without connecting to a head`() {
        val output = ByteArrayOutputStream()
        System.setOut(PrintStream(output))

        val exitCode = QalipsisBootstrap().start(arrayOf("factory", "--step-types"))

        assertThat(exitCode).isEqualTo(0)
        val line = output.toString().lineSequence().single { it.startsWith(QalipsisApplicationContext.STEP_TYPES_PREFIX) }
        assertThat(line).all {
            contains("\"returns\"")
            contains("\"verify\"")
        }
        assertNotEquals(0, QalipsisBootstrap().start(arrayOf("head", "--step-types")))
    }

    private fun declareProvider(classpathRoot: File, provider: Class<out ScenarioLoaderProvider>) {
        File(classpathRoot, "META-INF/services/qalipsis/scenarioLoaderProviders").apply { parentFile.mkdirs() }
            .writeText(provider.name)
    }

    /**
     * Runs QALIPSIS in its own process, with [directory] in the classpath, and returns the exit code and the output.
     */
    private fun runProcess(directory: File, vararg arguments: String): Pair<Int, String> {
        val output = File(directory, "output.log")
        val process = ProcessBuilder(
            File(System.getProperty("java.home"), "bin/java").absolutePath,
            "-Djava.awt.headless=true",
            "-cp", System.getProperty("java.class.path") + File.pathSeparator + directory.absolutePath,
            Qalipsis::class.java.name,
            *arguments
        ).redirectErrorStream(true).redirectOutput(output).start()
        val exited = process.waitFor(45, TimeUnit.SECONDS)
        if (!exited) {
            process.destroyForcibly()
        }
        assertThat(exited).isTrue()
        return process.exitValue() to output.readText()
    }

    class ProvidedScenarios : ScenarioLoaderProvider {

        override fun loaders(injector: Injector): Collection<ScenarioLoader> = listOf(ProvidedScenario("provided-scenario"))
    }

    class ConflictingScenarios : ScenarioLoaderProvider {

        override fun loaders(injector: Injector): Collection<ScenarioLoader> = listOf(ProvidedScenario("do-nothing-scenario"))
    }

    private class ProvidedScenario(override val name: String) : ScenarioLoader {

        override val version = "1.0"

        override val builtAt: Instant = Instant.EPOCH

        override fun toString() = "the test file"

        override fun load(injector: Injector) {
            scenario { }.start()
                .returns(Unit)
                .onEach { println("The provided scenario was executed") }
                .blackHole()
        }
    }

    @Test
    @Timeout(30)
    internal fun `should start with property value`() {
        val randomValue = "${Math.random() * 100000}"
        val qalipsisBootstrap = QalipsisBootstrap()
        val exitCode = qalipsisBootstrap.start(
            arrayOf(
                "-a",
                "-s", "do-nothing-scenario",
                "-c", "property.test=$randomValue",
                "-c", "report.export.console-live.enabled=false",
                "-c", "logging.level.io.qalipsis.core.factory.orchestration=DEBUG",
                "-c", "logging.level.io.qalipsis.core.factory.orchestration.directives.listeners=TRACE",
                "-c", "logging.level.io.qalipsis.core.head.campaign=TRACE",
                "-c", "logging.level.io.qalipsis.core.factory.init.FactoryInitializerImpl=TRACE"
            )
        )
        assertEquals(0, exitCode)
        assertThat(
            qalipsisBootstrap.applicationContext.environment.getRequiredProperty(
                "property.test",
                String::class.java
            )
        )
            .isEqualTo(randomValue)
    }

    @Test
    @Timeout(20)
    internal fun `should exit properly on when a timeout occurs in the parent thread`() {
        // given
        val qalipsisBootstrap = QalipsisBootstrap()
        val thread = Thread {
            qalipsisBootstrap.start(
                arrayOf(
                    "-a",
                    "-s",
                    "do-nothing-scenario",
                    "-c",
                    "runtime.minimal-duration=5s",
                    "-c",
                    "report.export.console-live.enabled=false"
                )
            )
        }.apply { start() }
        Thread.sleep(2000)
        assertThat(qalipsisBootstrap.applicationContext.isRunning).isTrue()

        // when
        thread.interrupt()
        Thread.sleep(1000)

        // then
        assertThat(qalipsisBootstrap.applicationContext.isRunning).isFalse()
    }

    @Scenario("do-nothing-scenario")
    fun doNothingScenario() {
        scenario { }.start()
            .returns(Unit)
            .blackHole()
    }

    @Scenario("do-nothing-scenario-2")
    fun doNothingScenario2() = doNothingScenario()

    @Scenario("do-nothing-scenario-3")
    fun doNothingScenario3() = doNothingScenario()

    @Scenario("do-nothing-scenario-4")
    fun doNothingScenario4() = doNothingScenario()

    @Scenario("do-nothing-scenario-5")
    fun doNothingScenario5() = doNothingScenario()

    @Scenario("failing-scenario")
    fun failingScenario() {
        scenario {}.start()
            .pipe<Unit>()
            .verify { assertThat(true).isFalse() }
            .blackHole()
    }

    @Scenario("long-running-scenario")
    fun longRunningScenario() {
        scenario {}.start()
            .pipe<Unit>()
            .delay(Duration.ofSeconds(30))
            .blackHole()
    }
}
