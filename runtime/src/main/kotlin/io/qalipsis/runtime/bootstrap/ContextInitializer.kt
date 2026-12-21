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
import io.micronaut.context.ApplicationContextBuilder
import io.micronaut.context.env.Environment
import io.qalipsis.api.lang.supplyIf
import io.qalipsis.api.logging.LoggerHelper.logger
import io.qalipsis.api.scenario.ClasspathScenarioInitializer
import io.qalipsis.api.services.ServicesFiles
import io.qalipsis.core.configuration.ExecutionEnvironments
import io.qalipsis.core.factory.communication.FactoryChannel
import io.qalipsis.core.head.communication.HeadChannel
import io.qalipsis.runtime.MicronautBootstrap
import io.qalipsis.runtime.bootstrap.DeploymentRole.FACTORY
import io.qalipsis.runtime.bootstrap.DeploymentRole.HEAD
import io.qalipsis.runtime.bootstrap.DeploymentRole.STANDALONE
import java.io.File
import java.util.Properties

/**
 * Class in charge of initializing the [io.micronaut.context.ApplicationContext] for QALIPSIS.
 *
 * The arguments mirror the options of the command line, see [QalipsisBootstrap].
 *
 * @property role role of the process; when [DeploymentRole.AUTO], it is replaced by the role detected from the
 * libraries in the classpath while building the context.
 * @param commandLineEnvironments additional Micronaut environments, each entry possibly comma-separated.
 * @param commandLineConfiguration configuration properties as `name=value`, overriding the ones of the files.
 * @param scenariosSelectors comma-separated patterns of the scenarios to load (wildcards `*` and `?` supported),
 * blank to load all of them.
 * @param prompt prompts the campaign configuration on the console, then starts the campaign (standalone only).
 * @param autostart starts a campaign as soon as the scenarios are ready, from the configuration.
 * @param persistent stores the execution history and the state of the cluster in PostgreSQL rather than in memory
 * (head and standalone only).
 * @param withGui enables the web interface and its API, ignored when [autostart] is enabled (head and standalone only).
 * @param scenarioFiles files, directories or glob patterns of declarative scenarios to load in addition to the ones of
 * the classpath, `-` for the standard input (factory and standalone only).
 * @param scenarioFilesOnly ignores the scenarios of the classpath, to only load the ones of [scenarioFiles].
 * @param validate loads and verifies the scenarios without running any campaign, then exits (standalone only).
 * @param scenarioSchema file to write the JSON schema of the declarative scenarios into, then exits (standalone only).
 * @param stepTypes prints the types of the steps the declarative scenarios can use, then exits (factory and
 * standalone only).
 *
 * @author Eric Jessé
 */
class ContextInitializer(
    var role: DeploymentRole,
    private val commandLineEnvironments: Array<String>,
    private val commandLineConfiguration: Array<String>,
    private val scenariosSelectors: String,
    private val prompt: Boolean,
    private val autostart: Boolean,
    private val persistent: Boolean,
    private val withGui: Boolean,
    private val scenarioFiles: List<String> = emptyList(),
    private val scenarioFilesOnly: Boolean = false,
    private val validate: Boolean = false,
    private val scenarioSchema: File? = null,
    private val stepTypes: Boolean = false
) {

    /**
     * Creates and configures a [ApplicationContextBuilder] considering the different arguments received by
     * the program at startup.
     */
    fun build(): ApplicationContextBuilder {
        validateAndDetectRole()
        validateScenariosOptions()

        val properties = mutableMapOf<String, Any>()
        // Adds the build properties to the application context.
        BUILD_PROPERTIES.forEach { (k, v) -> properties[k.toString()] = v }

        val environments = linkedSetOf<String>()
        if (stepTypes) {
            configureStepTypesListing(environments)
        } else {
            when (role) {
                HEAD -> configureHead(environments, properties)
                FACTORY -> configureFactory(environments, properties)
                else -> configureStandalone(environments, properties)
            }
            environments.add("$role".lowercase())
        }
        val allEnvironments = environments.toList() + this.commandLineEnvironments
            .flatMap { it.split(",") }.map { it.trim() }.filter { it.isNotBlank() }.distinct()
        addFileSystemConfigurationFiles(allEnvironments)
        return ApplicationContext.builder()
            .environments(*allEnvironments.toTypedArray())
            .packages("io.qalipsis")
            .mainClass(MicronautBootstrap::class.java)
            .properties(properties)
            .deduceEnvironment(false)
            .args(*(commandLineConfiguration.map { "--$it" }.toTypedArray()))
            .banner(false)
    }

    /**
     * Verifies that the required dependencies are in the classpath and detect the role when in AUTO mode.
     */
    private fun validateAndDetectRole() {
        val hasFactoryClasses = kotlin.runCatching { FactoryChannel::class }.getOrNull() != null
        val hasHeadClasses = kotlin.runCatching { HeadChannel::class }.getOrNull() != null

        require(hasFactoryClasses || hasHeadClasses) { "Neither head nor factory libraries found in the classpath!" }

        when (role) {
            STANDALONE -> {
                require(hasHeadClasses) { "The head library is missing in the classpath!" }
                require(hasFactoryClasses) { "The factory library is missing in the classpath!" }
            }

            HEAD -> require(hasHeadClasses) { "The head library is missing in the classpath!" }
            FACTORY -> require(hasFactoryClasses) { "The factory library is missing in the classpath!" }
            else -> role = when {
                hasHeadClasses && hasFactoryClasses -> STANDALONE
                hasHeadClasses -> HEAD
                else -> FACTORY
            }.also {
                log.info { "Detected role based upon the available libraries: $it" }
            }
        }
    }

    /**
     * Verifies that the options related to the scenarios are supported by the role.
     */
    private fun validateScenariosOptions() {
        require(role != HEAD || !scenarioFilesOnly) {
            "The classpath of a head contains no scenario, the option to ignore them only applies to a standalone process or a factory"
        }
        require(!validate || role == STANDALONE) { "The scenarios can only be validated in standalone mode" }
        require(scenarioSchema == null || role == STANDALONE) {
            "The schema of the scenarios can only be generated in standalone mode"
        }
        require(!stepTypes || role != HEAD) { "The step types can only be listed by a factory or a standalone process" }
    }

    /**
     * Configures the context to only list the supported step types: the environment of the role is not activated,
     * so that no component connects to a head or any other infrastructure.
     */
    private fun configureStepTypesListing(environments: MutableCollection<String>) {
        log.info { "Starting QALIPSIS to list the supported step types" }
        environments += loadEnvironmentsFromPlugins()
        environments += listOf(Environment.CLI, ExecutionEnvironments.TRANSIENT)
    }

    /**
     * Verifies the existence of the configuration files in the classpath and the file system, and make them
     * accessible to the application context.
     *
     * See (Micronaut documentation)(https://docs.micronaut.io/latest/guide/#propertySource).
     */
    private fun addFileSystemConfigurationFiles(environments: List<String>) {
        val configurationFiles = mutableListOf<String>()

        // Search the additional files from the classpath.
        val sourceFileNames = loadExtraPropertySourcesNames()
        if (sourceFileNames.isNotEmpty()) {
            val allPostfixes = environments.map { "-$it" } + ""
            sourceFileNames.forEach { sourceName ->
                allPostfixes.forEach { postfix ->
                    CONFIGURATION_EXTENSIONS.forEach { ext ->
                        val fileName = "$sourceName$postfix.$ext"
                        supplyIf(this.javaClass.classLoader.getResource(fileName) != null) {
                            configurationFiles += "classpath:$fileName"
                        }
                    }
                }
            }
        }

        // Search in the file system.
        FILE_SYSTEM_CONFIGURATION_ROOTS.forEach { root ->
            val rootFile = File(System.getProperty("user.dir"), root)
            CONFIGURATION_EXTENSIONS.forEach { ext ->
                val configFile = File(rootFile, "${CONFIGURATION_FILE_NAME}.$ext")
                if (configFile.exists() && configFile.canRead()) {
                    configurationFiles += configFile.absolutePath
                }
            }
        }

        if (configurationFiles.isNotEmpty()) {
            log.info { "Loading the additional configuration from ${configurationFiles.joinToString()}" }
            System.setProperty(Environment.PROPERTY_SOURCES_KEY, configurationFiles.joinToString(","))
        } else {
            log.info { "No additional configuration to load" }
        }
    }

    /**
     * Loads the paths of the additional configuration files.
     */
    private fun loadExtraPropertySourcesNames(): Collection<String> {
        return this.javaClass.classLoader.getResources("META-INF/services/qalipsis/sources")
            .asSequence()
            .flatMap { file -> ServicesFiles.readFile(file.openStream()) }
            .flatMap { line -> line.split(",") }
            .map { line -> line.trim() }
            .filter { line -> line.isNotBlank() }
            .toSet()
    }

    /**
     * Configures the context when the process has to be deployed as a standalone process, which includes
     * a head and a factory.
     */
    private fun configureStandalone(
        environments: MutableCollection<String>,
        properties: MutableMap<String, Any>
    ) {
        environments += loadEnvironmentsFromPlugins()
        filterEnabledScenarios(properties)
        if (validate) {
            log.info { "Starting QALIPSIS to validate the scenarios" }
            environments += listOf(Environment.CLI, ExecutionEnvironments.TRANSIENT, ExecutionEnvironments.VALIDATE)
            return
        }
        if (scenarioSchema != null) {
            log.info { "Starting QALIPSIS to generate the schema of the scenarios" }
            environments += listOf(Environment.CLI, ExecutionEnvironments.TRANSIENT)
            return
        }
        log.info { "Starting QALIPSIS in standalone mode" }
        if (prompt) {
            if (!autostart) {
                environments.add(ExecutionEnvironments.AUTOSTART)
            }
            promptForConfiguration(properties)
        }
        // Do not run in server mode, exit as soon as the operations are complete.
        environments.add(Environment.CLI)

        if (autostart) {
            // Start the campaigns when everything is ready.
            log.info { "Starting QALIPSIS in autostart mode." }
            environments.add(ExecutionEnvironments.AUTOSTART)
        } else if (withGui) {
            log.info { "Starting QALIPSIS with the graphical user interface. The API is now accessible under the path `/api`." }
            environments.add(ExecutionEnvironments.GUI)
        }
        if (persistent) {
            environments.add(ExecutionEnvironments.POSTGRESQL)
        } else {
            environments.add(ExecutionEnvironments.TRANSIENT)
        }
    }

    /**
     * Configures the context when the process has to be deployed as a head. The scenario files are given to the head,
     * which can upload them.
     */
    private fun configureHead(environments: LinkedHashSet<String>, properties: MutableMap<String, Any>) {
        environments.add(ExecutionEnvironments.REDIS)
        if (scenarioFiles.isNotEmpty()) {
            properties[SCENARIO_FILES_PROPERTY] = scenarioFiles
        }
        if (autostart) {
            // Start the campaigns when everything is ready.
            log.info { "Starting QALIPSIS in autostart mode." }
            environments.add(ExecutionEnvironments.AUTOSTART)
        } else if (withGui) {
            log.info { "Starting QALIPSIS with the graphical user interface. The API is now accessible under the path `/api`." }
            environments.add(ExecutionEnvironments.GUI)
        }
        if (persistent) {
            environments.add(ExecutionEnvironments.POSTGRESQL)
        } else {
            environments.add(ExecutionEnvironments.TRANSIENT)
        }
    }

    /**
     * Configures the context when the process has to be deployed as a factory.
     */
    private fun configureFactory(
        environments: LinkedHashSet<String>,
        properties: MutableMap<String, Any>
    ) {
        environments += loadEnvironmentsFromPlugins()
        environments.add(ExecutionEnvironments.REDIS)
        filterEnabledScenarios(properties)
    }

    /**
     * Loads all the environments required by the QALIPSIS plugins present in the classpath.
     */
    private fun loadEnvironmentsFromPlugins(): Collection<String> {
        return if (role == STANDALONE || role == FACTORY) {
            val pluginsEnvironments = loadPlugins()
            if (pluginsEnvironments.isNotEmpty()) {
                log.info { "Loading the plugins ${pluginsEnvironments.joinToString()}" }
            } else {
                log.info { "No plugin was found" }
            }
            pluginsEnvironments
        } else {
            emptySet()
        }
    }

    /**
     * Loads the profiles defined in the plugins.
     */
    private fun loadPlugins(): Collection<String> {
        return this.javaClass.classLoader.getResources("META-INF/services/qalipsis/plugin")
            .asSequence()
            .flatMap { file -> ServicesFiles.readFile(file.openStream()) }
            .flatMap { it.split(",") }
            .map { it.trim() }
            .filter { it.isNotBlank() }
            .toSet()
    }

    /**
     * Adds the definition of the selectors for scenarios to load, others being ignored as if they were not
     * in the classpath, and the scenario files to load.
     */
    private fun filterEnabledScenarios(properties: MutableMap<String, Any>) {
        if (scenariosSelectors.isNotBlank()) {
            properties["scenarios-selectors"] = scenariosSelectors
        }
        if (scenarioFiles.isNotEmpty()) {
            properties[SCENARIO_FILES_PROPERTY] = scenarioFiles
        }
        if (scenarioFilesOnly) {
            properties[ClasspathScenarioInitializer.CLASSPATH_ENABLED_PROPERTY] = false
        }
    }

    /**
     * Prompts all the configuration parameters to start a campaign.
     */
    private fun promptForConfiguration(properties: MutableMap<String, Any>) {
        promptAndValidate(
            "Enter the name of your campaign or leave blank for default:",
            "A value is mandatory",
            { this.trim() },
            { true }
        ).apply {
            if (this.isNotBlank()) {
                properties["campaign.key"] = this
            }
        }
        val loadSelectionStrategy: Int = promptAndValidate(
            "Do you want to enter [1] a minion count by scenario or [2] a minion count multiplier?",
            "Please select 1 or 2",
            { this.toInt() },
            { it == 1 || it == 2 }
        )
        if (loadSelectionStrategy == 1) {
            promptAndValidate(
                "Enter the expected number of minions by scenario:",
                "Please enter a positive integer value",
                { this.toInt() },
                { it > 0 }
            ).apply {
                properties["campaign.minions-count-per-scenario"] = this
            }
        } else {
            promptAndValidate(
                "Enter the minions count multiplier (< 1 will reduce the default, > 1 will augment the default):",
                "Please enter a positive decimal value",
                { this.toDouble() },
                { it > 0 }
            ).apply {
                properties["campaign.minions-factor"] = this
            }
        }
        promptAndValidate(
            "Enter the ramp-up speed multiplier (< 1 will slow down, > 1 will accelerate):",
            "Please enter a positive decimal value",
            { this.toDouble() },
            { it > 0 }
        ).apply {
            properties["campaign.speed-factor"] = this
        }
    }

    /**
     * Prompts a value to enter and validate the input.
     * When the input is not valid, it is prompted again.
     */
    private fun <T> promptAndValidate(
        message: String, errorMessage: String, conversion: String.() -> T,
        validation: (T) -> Boolean
    ): T {
        var choice: T? = null
        while (choice == null) {
            print("$message ")
            try {
                choice = readLine()?.conversion()
                if (choice == null || !validation(choice)) {
                    println("ERROR: $errorMessage")
                    choice = null
                }
            } catch (e: Exception) {
                println("ERROR: $errorMessage")
            }
        }
        return choice
    }

    private companion object {

        /**
         * Name of the configuration file.
         */
        const val CONFIGURATION_FILE_NAME = "qalipsis"

        /**
         * Property of the paths of the declarative scenario files, read by the scenario descriptor module.
         */
        const val SCENARIO_FILES_PROPERTY = "scenarios.descriptors.paths"

        /**
         * List of root folders where to look for configuration files.
         */
        val FILE_SYSTEM_CONFIGURATION_ROOTS = listOf("./config", ".")

        /**
         * List of extensions for configuration files.
         */
        val CONFIGURATION_EXTENSIONS = listOf("properties", "json", "yml", "yaml")

        val BUILD_PROPERTIES = Properties().apply {
            ContextInitializer::class.java.getResourceAsStream("/build.properties")?.use { load(it) }
        }

        val log = logger()
    }

}