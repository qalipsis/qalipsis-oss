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

import io.micronaut.context.ApplicationContext
import io.micronaut.context.banner.Banner
import io.micronaut.context.banner.ResourceBanner
import io.micronaut.core.io.scan.ClassPathResourceLoader
import io.micronaut.runtime.EmbeddedApplication
import io.qalipsis.api.coroutines.CoroutineScopeProvider
import io.qalipsis.api.lang.tryAndLogOrNull
import io.qalipsis.api.logging.LoggerHelper.logger
import io.qalipsis.core.configuration.ExecutionEnvironments
import io.qalipsis.core.factory.init.ScenariosInitializer
import io.qalipsis.core.lifetime.ExitStatusException
import io.qalipsis.core.lifetime.FactoryStartupComponent
import io.qalipsis.core.lifetime.HeadStartupComponent
import io.qalipsis.core.lifetime.ProcessBlocker
import io.qalipsis.core.lifetime.ProcessExitCodeSupplier
import io.qalipsis.core.scenario.CampaignSpecificationBuilder
import io.qalipsis.core.scenario.ScenarioSchemaProvider
import kotlinx.coroutines.runBlocking
import java.io.File
import java.io.PrintStream
import java.util.Optional

/**
 * Application context for the runtime of QALIPSIS.
 *
 * @author Eric Jessé
 */
class QalipsisApplicationContext(
    private val role: DeploymentRole,
    private val scenarioSchema: File? = null,
    private val stepTypes: Boolean = false
) {

    private lateinit var applicationContext: ApplicationContext

    private lateinit var activeEnvironments: Collection<String>

    private lateinit var processBlockers: List<ProcessBlocker>

    private lateinit var processExitCodeSuppliers: List<ProcessExitCodeSupplier>

    private var embeddedApplication: Optional<EmbeddedApplication<*>> = Optional.empty()

    private var exitCode = 0

    fun execute(applicationContext: ApplicationContext): Int {
        this.applicationContext = applicationContext
        printBanner()
        activeEnvironments = applicationContext.environment.activeNames
        if (stepTypes) {
            return printStepTypes()
        }
        if (scenarioSchema != null) {
            return writeScenarioSchema(scenarioSchema)
        }
        if (ExecutionEnvironments.VALIDATE in activeEnvironments) {
            return validateScenarios()
        }
        processBlockers =
            applicationContext.getBeansOfType(ProcessBlocker::class.java).sortedBy(ProcessBlocker::getOrder)
        processExitCodeSuppliers = applicationContext.getBeansOfType(ProcessExitCodeSupplier::class.java)
            .sortedBy(ProcessExitCodeSupplier::getOrder)
        embeddedApplication = applicationContext.findBean(EmbeddedApplication::class.java)

        // Starts the webserver only when the head starts in non-autostart mode.
        startWebServerWhenRequired(embeddedApplication)

        try {
            doExecute(processBlockers, processExitCodeSuppliers)
        } catch (e: Exception) {
            if (e is ExitStatusException && e.exitStatus >= 200) { // QALIPSIS started by the execution failed.
                log.error { "QALIPSIS execution failed: ${e.message}" }
            } else if (log.isDebugEnabled && e !is ExitStatusException) {
                log.error(e) { "QALIPSIS could not start: ${e.message}" }
            } else {
                log.error { "QALIPSIS could not start: ${e.message}" }
            }
            exitCode = (e as? ExitStatusException)?.exitStatus ?: exitCode.takeIf { it != 0 } ?: 2
            log.debug { "Cancelling all the process blockers" }
            processBlockers.forEach { blocker ->
                runCatching {
                    blocker.cancel()
                    applicationContext.destroyBean(blocker)
                }
            }
            log.debug { "Forcing all the coroutine scope providers to close" }
            applicationContext.getBeansOfType(CoroutineScopeProvider::class.java).forEach {
                runCatching {
                    applicationContext.destroyBean(it)
                }
            }
        }

        return exitCode
    }

    /**
     * Writes the JSON Schema of the declarative scenarios, describing the steps of the plugins of the classpath.
     *
     * @return [VALID_EXIT_CODE] when the schema was written, [INVALID_EXIT_CODE] otherwise
     */
    private fun writeScenarioSchema(file: File): Int = try {
        file.absoluteFile.parentFile.mkdirs()
        file.writeText(applicationContext.getBean(ScenarioSchemaProvider::class.java).schema())
        println("The schema of the scenarios was written into ${file.absolutePath}")
        VALID_EXIT_CODE
    } catch (e: Exception) {
        log.error { "The schema of the scenarios could not be written: ${e.message}" }
        log.debug(e) { e.message }
        INVALID_EXIT_CODE
    }

    /**
     * Prints the types of the steps the declarative scenarios can use, as a JSON array on a single line prefixed by
     * [STEP_TYPES_PREFIX], so that tools reading the output can find it among the logs.
     *
     * @return [VALID_EXIT_CODE] when the types were printed, [INVALID_EXIT_CODE] otherwise
     */
    private fun printStepTypes(): Int = try {
        val types = applicationContext.getBeansOfType(CampaignSpecificationBuilder::class.java)
            .flatMapTo(sortedSetOf()) { it.stepTypes }
        println(STEP_TYPES_PREFIX + types.joinToString(",", "[", "]") { "\"${it.replace("\\", "\\\\").replace("\"", "\\\"")}\"" })
        VALID_EXIT_CODE
    } catch (e: Exception) {
        log.error { "The step types could not be listed: ${e.message}" }
        log.debug(e) { e.message }
        INVALID_EXIT_CODE
    }

    /**
     * Loads and converts the scenarios without starting anything else, and prints their summaries.
     *
     * @return [VALID_EXIT_CODE] when all the scenarios are valid, [INVALID_EXIT_CODE] otherwise
     */
    private fun validateScenarios(): Int = try {
        val scenarios = applicationContext.getBean(ScenariosInitializer::class.java).validate()
        scenarios.sortedBy { it.name }.forEach { scenario ->
            println(
                "Scenario ${scenario.name} (version ${scenario.version}): ${scenario.minionsCount} minion(s), " +
                        "${scenario.dags.size} DAG(s)" + scenario.description?.let { " - $it" }.orEmpty()
            )
        }
        println("${scenarios.size} valid scenario(s)")
        VALID_EXIT_CODE
    } catch (e: Exception) {
        // The wrapping exceptions repeat the class of their cause in their message.
        val cause = generateSequence<Throwable>(e) { (it as? ExitStatusException)?.cause }.last()
        log.error { "The scenarios are not valid: ${cause.message}" }
        log.debug(cause) { cause.message }
        INVALID_EXIT_CODE
    }

    /**
     * Print the QALIPSIS banner with version.
     */
    private fun printBanner() {
        resolveBanner(System.out).print()
    }


    /**
     * Print the QALIPSIS banner with version.
     */
    private fun resolveBanner(out: PrintStream): Banner {
        val bannerFile = when (role) {
            DeploymentRole.HEAD -> "qalipsis-head-banner.txt"
            DeploymentRole.FACTORY -> "qalipsis-factory-banner.txt"
            else -> "qalipsis-banner.txt"
        }
        return ClassPathResourceLoader.defaultLoader(javaClass.classLoader).getResource("banners/$bannerFile")
            .map { ResourceBanner(it, out) }.get()
    }

    /**
     * Starts the embedded webserver when the process has a head and dies not run in autostart mode.
     */
    private fun startWebServerWhenRequired(embeddedApplication: Optional<EmbeddedApplication<*>>) {
        if ((role == DeploymentRole.HEAD || role == DeploymentRole.STANDALONE) && ExecutionEnvironments.AUTOSTART !in applicationContext.environment.activeNames) {
            embeddedApplication.ifPresent { it.start() }
        }
    }

    /**
     * Executes the Qalipsis main thread.
     */
    private fun doExecute(
        processBlockers: Collection<ProcessBlocker>,
        processExitCodeSuppliers: Collection<ProcessExitCodeSupplier>
    ) {
        // Forces the loading of key services.
        if (role == DeploymentRole.STANDALONE || role == DeploymentRole.HEAD) {
            log.info { "Starting the head services" }
            startHead()
        }
        if (role == DeploymentRole.STANDALONE || role == DeploymentRole.FACTORY) {
            log.info { "Starting the factory services" }
            startFactory()
        }
        awaitProcessBlockers(processBlockers)
        awaitProcessExitCodeSuppliers(processExitCodeSuppliers)
    }

    /**
     * Starts the head components.
     */
    private fun startHead() {
        log.trace { "Triggering startup components for the head..." }
        val headerStarters = applicationContext.getBeansOfType(HeadStartupComponent::class.java)
            .sortedBy(HeadStartupComponent::getStartupOrder)
        for (starter in headerStarters) {
            log.trace { "Triggering ${starter::class.simpleName}" }
            starter.init()
            log.trace { "Triggered ${starter::class.simpleName}" }
        }
    }

    /**
     * Starts the factory components.
     */
    private fun startFactory() {
        log.trace { "Triggering startup components for the factory..." }
        val factoryStarters = applicationContext.getBeansOfType(FactoryStartupComponent::class.java)
            .sortedBy(FactoryStartupComponent::getStartupOrder)
        for (starter in factoryStarters) {
            log.trace { "Triggering ${starter::class.simpleName}" }
            starter.init()
            log.trace { "Triggered ${starter::class.simpleName}" }
        }
    }

    /**
     * Wait for all the active [ProcessBlocker] to be completed.
     * [ProcessBlocker]s are barrier that keeps the main thread running until all the required operations
     * are complete.
     *
     * Look at the details of their implementations and their conditions of activation.
     */
    private fun awaitProcessBlockers(processBlockers: Collection<ProcessBlocker>) {
        if (processBlockers.isNotEmpty()) {
            runBlocking {
                log.debug { "${processBlockers.size} service(s) to wait before exiting the process: ${processBlockers.joinToString { blocker -> "${blocker::class.simpleName}" }}" }
                processBlockers.forEach { blocker ->
                    log.debug { "Waiting for ${blocker::class.simpleName} to complete..." }
                    blocker.join()
                    log.debug { "${blocker::class.simpleName} completed" }
                }
            }
        }
    }

    /**
     * Once the [ProcessBlocker]s were all release and the process is about to leave, [ProcessExitCodeSupplier]
     * are requested to give an exit status to the overall process.
     */
    private fun awaitProcessExitCodeSuppliers(processExitCodeSuppliers: Collection<ProcessExitCodeSupplier>) {
        if (exitCode == 0 && processExitCodeSuppliers.isNotEmpty()) {
            runBlocking {
                log.debug { "${processExitCodeSuppliers.size} exit status suppliers to verify: ${processExitCodeSuppliers.joinToString { supplier -> "${supplier::class.simpleName}" }}" }
                val processExitCodeSuppliersIterator = processExitCodeSuppliers.iterator()
                var exitStatus = Optional.empty<Int>()
                while (exitStatus.isEmpty && processExitCodeSuppliersIterator.hasNext()) {
                    val supplier = processExitCodeSuppliersIterator.next()
                    log.debug { "Awaiting exit status from ${supplier::class.simpleName}" }
                    exitStatus = supplier.await()
                    exitStatus.ifPresent {
                        log.debug { "Status $it returned by ${supplier::class.simpleName}" }
                    }
                }
                exitCode = exitStatus.orElse(0)
            }
        }
    }

    /**
     * Stops the embedded server if it is still running.
     */
    fun shutdown() {
        try {
            if (applicationContext.isRunning) {
                applicationContext.close()
            }
        } catch (e: Exception) {
            if (e !is UninitializedPropertyAccessException) {
                log.error(e) { "An error occurred while stopping the application: ${e.message}" }
            }
        }
        tryAndLogOrNull(log) {
            embeddedApplication.ifPresent { embedded ->
                if (embedded.isRunning) {
                    embedded.stop()
                }
            }
        }
    }

    companion object {

        /**
         * Prefix of the line printing the supported step types, followed by their JSON array.
         */
        const val STEP_TYPES_PREFIX = "Supported step types: "

        private const val VALID_EXIT_CODE = 0

        private const val INVALID_EXIT_CODE = 1

        private val log = logger()
    }
}