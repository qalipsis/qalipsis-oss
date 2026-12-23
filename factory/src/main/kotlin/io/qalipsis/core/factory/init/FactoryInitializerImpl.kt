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

package io.qalipsis.core.factory.init

import io.aerisconsulting.catadioptre.KTestable
import io.micronaut.context.annotation.Property
import io.micronaut.context.annotation.Requires
import io.micronaut.core.order.Ordered
import io.micronaut.validation.Validated
import io.qalipsis.api.Executors
import io.qalipsis.api.constraints.PositiveDuration
import io.qalipsis.api.context.DirectedAcyclicGraphName
import io.qalipsis.api.context.ScenarioName
import io.qalipsis.api.exceptions.InvalidSpecificationException
import io.qalipsis.api.logging.LoggerHelper.logger
import io.qalipsis.api.retry.NoRetryPolicy
import io.qalipsis.api.runtime.DirectedAcyclicGraph
import io.qalipsis.api.runtime.Scenario
import io.qalipsis.api.scenario.ConfiguredScenarioSpecification
import io.qalipsis.api.scenario.ScenarioSource
import io.qalipsis.api.scenario.ScenarioSpecification
import io.qalipsis.api.scenario.ScenarioSpecificationsKeeper
import io.qalipsis.api.scenario.StepSpecificationRegistry
import io.qalipsis.api.steps.ErrorProcessingStep
import io.qalipsis.api.steps.SingletonStepSpecification
import io.qalipsis.api.steps.Step
import io.qalipsis.api.steps.StepCreationContextImpl
import io.qalipsis.api.steps.StepNames
import io.qalipsis.api.steps.StepSpecification
import io.qalipsis.api.steps.StepSpecificationConverter
import io.qalipsis.api.steps.StepSpecificationDecoratorConverter
import io.qalipsis.core.annotations.LogInput
import io.qalipsis.core.annotations.LogInputAndOutput
import io.qalipsis.core.campaigns.ScenarioConfiguration
import io.qalipsis.core.campaigns.ScenarioSummary
import io.qalipsis.core.configuration.ExecutionEnvironments
import io.qalipsis.core.factory.communication.FactoryChannel
import io.qalipsis.core.factory.configuration.FactoryConfiguration
import io.qalipsis.core.factory.orchestration.LocalAssignmentStore
import io.qalipsis.core.factory.orchestration.MinionsKeeper
import io.qalipsis.core.factory.orchestration.Runner
import io.qalipsis.core.factory.orchestration.ScenarioImpl
import io.qalipsis.core.factory.orchestration.ScenarioRegistry
import io.qalipsis.core.factory.orchestration.StepUtils.type
import io.qalipsis.core.factory.steps.MinionsKeeperAware
import io.qalipsis.core.factory.steps.PipeStep
import io.qalipsis.core.factory.steps.RunnerAware
import io.qalipsis.core.lifetime.ExitStatusException
import io.qalipsis.core.lifetime.FactoryStartupComponent
import io.qalipsis.core.scenario.CampaignSpecificationBuilder
import jakarta.annotation.Nullable
import jakarta.annotation.PreDestroy
import jakarta.inject.Named
import jakarta.inject.Singleton
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import java.time.Duration
import java.util.concurrent.CompletableFuture
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import javax.validation.Valid

/**
 * Default implementation of [ScenariosInitializer].
 *
 * @author Eric Jessé
 */
@Singleton
@Validated
@Requires(env = [ExecutionEnvironments.FACTORY, ExecutionEnvironments.STANDALONE])
class FactoryInitializerImpl(
    @Named(Executors.GLOBAL_EXECUTOR_NAME) private val coroutineDispatcher: CoroutineDispatcher,
    private val initializationContext: InitializationContext,
    private val scenarioRegistry: ScenarioRegistry,
    private val scenarioSpecificationsKeeper: ScenarioSpecificationsKeeper,
    private val stepSpecificationConverters: List<StepSpecificationConverter<*>>,
    stepSpecificationDecoratorConverters: List<StepSpecificationDecoratorConverter<*>>,
    private val runner: Runner,
    private val minionsKeeper: MinionsKeeper,
    private val dagTransitionStepFactory: DagTransitionStepFactory,
    private val factoryChannel: FactoryChannel,
    private val factoryConfiguration: FactoryConfiguration,
    @Nullable private val handshakeBlocker: HandshakeBlocker?,
    @PositiveDuration
    @Property(name = "scenario.conversion.timeout", defaultValue = "5s")
    private val conversionTimeout: Duration,
    @Property(name = "scenario.allow-empty", defaultValue = "false")
    private val allowEmptyScenario: Boolean = false,
    private val localAssignmentStore: LocalAssignmentStore,
    private val campaignSpecificationBuilders: Collection<CampaignSpecificationBuilder> = emptyList()
) : ScenariosInitializer, FactoryStartupComponent {

    /**
     * Types of the steps the factory can build in the declarative scenarios received with the campaigns.
     */
    private val stepTypes by lazy { campaignSpecificationBuilders.flatMapTo(sortedSetOf()) { it.stepTypes } }

    /**
     * Scenarios of the factory replaced by the ones built for a campaign, by name, `null` when the campaign added it.
     */
    private val replacedScenarios = mutableMapOf<ScenarioName, Scenario?>()

    init {
        require(stepSpecificationConverters.isNotEmpty()) { "No step specification converter was found" }
        require(stepSpecificationDecoratorConverters.isNotEmpty()) { "No step decorator converter was found" }
    }

    /**
     * Collection of DAGs accessible by scenario and DAG ID.
     */
    private val dagsByScenario: MutableMap<ScenarioName, MutableMap<DirectedAcyclicGraphName, DirectedAcyclicGraph>> =
        ConcurrentHashMap()

    // Sort the decorator converters in the expected order.
    private val stepSpecificationDecoratorConverters = stepSpecificationDecoratorConverters.sortedBy { it.order }

    private lateinit var scenarioSpecs: Map<ScenarioName, ScenarioSpecification>

    override fun getStartupOrder() = Ordered.LOWEST_PRECEDENCE

    override fun init() {
        try {
            refresh()
        } catch (e: Exception) {
            if (e is IllegalArgumentException || e.cause is IllegalArgumentException) {
                log.error { "${e.message}" }
            } else {
                log.error(e) { "${e.message}" }
            }
            handshakeBlocker?.cancel()
            throw e
        }
    }

    @Synchronized
    override fun refresh() {
        CompletableFuture.supplyAsync {
            try {
                val allScenarios = loadAndConvertAll()
                runBlocking(coroutineDispatcher) {
                    initializationContext.startHandshake(allScenarios, stepTypes)
                }
                Result.success(Unit)
            } catch (e: ExitStatusException) {
                Result.failure(e)
            } catch (e: Exception) {
                Result.failure(ExitStatusException(e, 103))
            }
        }.get(conversionTimeout.toMillis(), TimeUnit.MILLISECONDS).getOrThrow()
    }

    override fun validate(): Collection<Scenario> = loadAndConvertAll()

    /**
     * Reloads the specifications of the enabled scenarios and converts them into executable scenarios, replacing
     * the scenarios previously converted. On failure, the previous scenarios are restored.
     */
    private fun loadAndConvertAll(): List<Scenario> {
        restoreReplacedScenarios()
        val previousScenarios = scenarioRegistry.all().toList()
        val scenarios = try {
            convertAll()
        } catch (e: Exception) {
            restore(previousScenarios)
            throw e
        }
        retire(previousScenarios, scenarios)
        return scenarios
    }

    /**
     * Puts the [previousScenarios] back in place of the scenarios converted by a failed refresh.
     *
     * The DAGs are not rebuilt: the previous scenarios are only destroyed by [retire] once a refresh succeeds, so
     * they still hold the DAGs and steps built when they were converted. Only the index [dagsByScenario] is filled
     * again from them.
     */
    private fun restore(previousScenarios: Collection<Scenario>) {
        val previousByName = previousScenarios.associateBy { it.name }
        scenarioRegistry.all().filter { previousByName[it.name] !== it }.forEach { scenario ->
            scenarioRegistry.remove(scenario.name)
            dagsByScenario.remove(scenario.name)
            scenario.destroy()
        }
        previousScenarios.forEach { scenario ->
            scenarioRegistry.add(scenario)
            dagsByScenario[scenario.name] = scenario.dags.associateByTo(ConcurrentHashMap()) { it.name }
        }
    }

    /**
     * Destroys the [previousScenarios], replaced by [scenarios] or no longer existing.
     */
    private fun retire(previousScenarios: Collection<Scenario>, scenarios: Collection<Scenario>) {
        val remainingNames = scenarios.mapTo(mutableSetOf()) { it.name }
        previousScenarios.forEach { scenario ->
            if (scenario.name !in remainingNames) {
                log.info { "The scenario ${scenario.name} no longer exists" }
                scenarioRegistry.remove(scenario.name)
                dagsByScenario.remove(scenario.name)
            }
            scenario.destroy()
        }
    }

    @Synchronized
    override fun configureScenarios(scenarios: Map<ScenarioName, ScenarioConfiguration>) {
        restoreReplacedScenarios()
        try {
            scenarios.forEach { (name, scenario) -> buildForCampaign(name, scenario)?.let { install(name, it) } }
        } catch (e: Exception) {
            restoreReplacedScenarios()
            throw e
        }
    }

    /**
     * Builds the specification of [scenarioName] for the campaign, or returns `null` when the scenario of the factory
     * can be used as is.
     */
    private fun buildForCampaign(scenarioName: ScenarioName, scenario: ScenarioConfiguration): ConfiguredScenarioSpecification? {
        val descriptor = scenario.descriptor.takeIf(String::isNotBlank)
        return when {
            descriptor != null -> {
                require(scenarioRegistry[scenarioName]?.source != ScenarioSource.CODE) {
                    "The scenario $scenarioName of the factory is written in Kotlin and cannot be replaced by a declarative scenario"
                }
                val built = campaignSpecificationBuilders.firstNotNullOfOrNull {
                    it.build(scenarioName, descriptor, scenario.configuration)
                }
                requireNotNull(built) { "The factory does not support the declarative scenarios" }
            }

            scenario.configuration.isNotEmpty() && scenarioName in scenarioRegistry -> {
                val specification = scenarioSpecs[scenarioName] as ConfiguredScenarioSpecification
                val built = campaignSpecificationBuilders.firstNotNullOfOrNull { it.build(specification, scenario.configuration) }
                requireNotNull(built) { "The scenario $scenarioName does not support a configuration for the campaign" }
            }

            else -> null
        }
    }

    /**
     * Converts the scenario [scenarioName] from [specification], in place of the one of the factory if any.
     */
    private fun install(scenarioName: ScenarioName, specification: ConfiguredScenarioSpecification) {
        log.info { "Converting the scenario $scenarioName for the campaign" }
        replacedScenarios[scenarioName] = scenarioRegistry[scenarioName]
        val scenario = convertScenario(scenarioName, specification)
        dagsByScenario[scenarioName] = scenario.dags.associateByTo(ConcurrentHashMap()) { it.name }
    }

    @Synchronized
    override fun restoreScenarios() = restoreReplacedScenarios()

    override fun dryRun(
        descriptor: String,
        configuration: Map<ScenarioName, Map<String, String>>?
    ): Collection<ScenarioSummary> {
        val specifications = requireNotNull(campaignSpecificationBuilders.firstNotNullOfOrNull { it.buildAll(descriptor, configuration) }) {
            "The factory does not support the declarative scenarios"
        }
        return specifications.map { (scenarioName, specification) ->
            val scenario = buildScenario(scenarioName, specification, register = false)
            try {
                scenario.toSummary()
            } finally {
                scenario.destroy()
            }
        }
    }

    /**
     * Not synchronized, to be called from a refresh, which runs in another thread while holding the lock.
     */
    private fun restoreReplacedScenarios() {
        replacedScenarios.forEach { (name, original) ->
            scenarioRegistry[name]?.takeIf { it !== original }?.destroy()
            if (original != null) {
                scenarioRegistry.add(original)
                dagsByScenario[name] = original.dags.associateByTo(ConcurrentHashMap()) { it.name }
            } else {
                scenarioRegistry.remove(name)
                dagsByScenario.remove(name)
            }
        }
        replacedScenarios.clear()
    }

    private fun convertAll(): List<Scenario> {
        log.info { "Refreshing the scenarios specifications" }
        scenarioSpecificationsKeeper.reload()

        scenarioSpecs = scenarioSpecificationsKeeper.scenariosSpecifications

        if (scenarioSpecs.isEmpty() && !allowEmptyScenario) {
            throw ExitStatusException(IllegalArgumentException("No enabled scenario could be found"), 102)
        }

        return scenarioSpecs.map { (scenarioName, scenarioSpecification) ->
            scenarioSpecification as ConfiguredScenarioSpecification
            require(scenarioSpecification.size <= factoryConfiguration.campaign.maxScenarioStepSpecificationsCount)
            { "The maximal number of steps in a scenario should not exceed ${factoryConfiguration.campaign.maxScenarioStepSpecificationsCount}, but was ${scenarioSpecification.size}" }

            log.info { "Converting the scenario specification $scenarioName" }
            convertScenario(scenarioName, scenarioSpecification).also { scenario ->
                dagsByScenario[scenarioName] = scenario.dags.associateByTo(ConcurrentHashMap()) { it.name }
                log.info { "Conversion of the scenario specification $scenarioName is complete" }
            }
        }
    }

    @PreDestroy
    fun destroy() {
        runBlocking(coroutineDispatcher) {
            log.info { "Stopping all the scenarios..." }
            dagsByScenario.keys.mapNotNull(scenarioRegistry::get).forEach(Scenario::destroy)
            log.info { "All the scenarios were stopped..." }
        }
    }

    @LogInputAndOutput
    @KTestable
    protected fun convertScenario(
        scenarioName: ScenarioName,
        scenarioSpecification: ConfiguredScenarioSpecification
    ): Scenario = buildScenario(scenarioName, scenarioSpecification, register = true)

    /**
     * Converts [scenarioSpecification] into a [Scenario], made available in the factory when [register] is `true`.
     */
    private fun buildScenario(
        scenarioName: ScenarioName,
        scenarioSpecification: ConfiguredScenarioSpecification,
        register: Boolean
    ): Scenario {
        if (scenarioSpecification.dagsUnderLoad.isEmpty()) {
            throw InvalidSpecificationException(
                "There is no main branch defined in scenario $scenarioName, please prefix at least one root branch with 'start()'"
            )
        }

        val executionProfile = scenarioSpecification.executionProfile ?: throw InvalidSpecificationException(
            "The scenario $scenarioName requires an execution profile"
        )
        val defaultRetryPolicy = scenarioSpecification.retryPolicy ?: NoRetryPolicy()
        val scenario = ScenarioImpl(
            name = scenarioName,
            description = scenarioSpecification.description,
            version = scenarioSpecification.version,
            builtAt = scenarioSpecification.builtAt,
            source = scenarioSpecification.source,
            parameters = scenarioSpecification.parameters,
            stepTypes = scenarioSpecification.stepTypes,
            executionProfile = executionProfile,
            defaultRetryPolicy = defaultRetryPolicy,
            minionsCount = scenarioSpecification.minionsCount,
            factoryChannel = factoryChannel,
            localAssignmentStore = localAssignmentStore
        )
        StepSpecificationNames.resolve(scenarioName, scenarioSpecification.rootSteps)
        if (register) {
            scenarioRegistry.add(scenario)
        }

        runBlocking(coroutineDispatcher) {
            @Suppress("UNCHECKED_CAST")
            convertNextSteps(
                scenarioSpecification, scenario, null, null,
                scenarioSpecification.rootSteps as List<StepSpecification<Any?, Any?, *>>
            )
        }
        require(scenario.dags.size >= scenarioSpecification.dagsCount) {
            "Not all the DAGs were created, only ${scenario.dags.joinToString(", ") { it.name }} were found"
        }
        return scenario
    }

    @LogInput
    internal suspend fun convertNextSteps(
        scenarioSpecification: ConfiguredScenarioSpecification,
        scenario: Scenario,
        parentStep: Step<*, *>?,
        parentDag: DirectedAcyclicGraph?,
        stepsSpecifications: List<StepSpecification<Any?, Any?, *>>
    ) {
        val hasStepInSameDag = stepsSpecifications.any { it.directedAcyclicGraphName == parentDag?.name }
        decorateStepForDagEndIfRequired(parentDag, stepsSpecifications, parentStep)
        coroutineScope {
            stepsSpecifications.map { stepSpecification ->
                launch {
                    convertStepRecursively(
                        scenarioSpecification = scenarioSpecification,
                        scenario = scenario,
                        parentDag = parentDag,
                        parentStep = parentStep,
                        stepSpecification = stepSpecification,
                        notifyPotentialDagCompletion = !hasStepInSameDag
                    )
                }
            }
        }.forEach { job -> job.join() }
    }

    /**
     * Verifies whether the DAG is coming to its end and adds a convenient step
     */
    private suspend fun decorateStepForDagEndIfRequired(
        parentDag: DirectedAcyclicGraph?,
        stepsSpecifications: List<StepSpecification<Any?, Any?, *>>,
        parentStep: Step<*, *>?
    ) {
        if (parentDag != null && parentStep != null && stepsSpecifications.isEmpty()) {
            // Adds a PipeStep for security of concurrency between the executed steps and the completion of the DAG.
            // TODO This workaround should be removed in a later version.
            val pipeStep = PipeStep<Any?>(StepNames.technical("dag-end-pipe", parentDag.name, parentStep.name))
            parentDag.addStep(pipeStep)
            parentStep.addNext(pipeStep)

            // Adds a DeadEndStep step at the end of a DAG to notify that there is nothing after.
            val deadEndStep =
                dagTransitionStepFactory.createDeadEnd(
                    StepNames.technical("dead-end", parentDag.name, parentStep.name),
                    parentDag.name
                )
            parentDag.addStep(deadEndStep)
            pipeStep.addNext(deadEndStep)
        }
    }

    private suspend fun convertStepRecursively(
        scenarioSpecification: ConfiguredScenarioSpecification,
        scenario: Scenario,
        parentDag: DirectedAcyclicGraph?,
        parentStep: Step<*, *>?,
        stepSpecification: StepSpecification<Any?, Any?, *>,
        notifyPotentialDagCompletion: Boolean
    ) {
        log.debug {
            "Creating step ${stepSpecification.name.takeIf(String::isNotBlank) ?: "<no specified name>"} specified by ${stepSpecification::class.qualifiedName} with parent ${parentStep?.name ?: "<ROOT>"} in DAG ${stepSpecification.directedAcyclicGraphName}"
        }
        verifySingletonPlacement(scenario, stepSpecification, parentDag)

        val actualParent =
            if (parentDag != null
                && parentStep != null
                && stepSpecification.directedAcyclicGraphName != parentDag.name
            ) {
                // Adds a PipeStep for security of concurrency between the executed steps and the completion of the DAG.
                // TODO This workaround should be removed in a later version.
                val pipeStep = PipeStep<Any?>(
                    StepNames.technical("pre-dag-transition", parentDag.name, parentStep.name, stepSpecification.name)
                )
                parentDag.addStep(pipeStep)
                parentStep.addNext(pipeStep)

                // Adds a DagTransitionStep step at the end of a DAG to notify the change to a new DAG.
                val dagTransitionStep = dagTransitionStepFactory.createTransition(
                    stepName = StepNames.technical(
                        "dag-transition", parentDag.name, parentStep.name, stepSpecification.name
                    ),
                    sourceDagId = parentDag.name,
                    targetDagId = stepSpecification.directedAcyclicGraphName,
                    notifyDagCompletion = notifyPotentialDagCompletion
                )
                parentDag.addStep(dagTransitionStep)
                pipeStep.addNext(dagTransitionStep)
                dagTransitionStep
            } else {
                parentStep
            }

        // Get or create the DAG to attach the step.
        val dag = scenario.createIfAbsent(stepSpecification.directedAcyclicGraphName) { dagId ->
            createNewDag(dagId, stepSpecification, scenarioSpecification, parentDag, scenario)
        }

        val context =
            StepCreationContextImpl(scenarioSpecification as StepSpecificationRegistry, dag, stepSpecification)
        convertSingleStep(context)

        // Injects the dependencies on the converted step.
        context.createdStep?.let(this::injectDependencies)

        decorateStep(context)
        context.createdStep?.let { step ->
            // Injects the dependencies on the decorated step, additionally to the converted one.
            injectDependencies(step)
            step.init()
            dag.addStep(step)
            actualParent?.let { ps ->
                @Suppress("UNCHECKED_CAST")
                (ps as Step<*, Any?>).addNext(step as Step<Any?, *>)
            }

            @Suppress("UNCHECKED_CAST")
            convertNextSteps(
                scenarioSpecification, scenario, step, dag,
                stepSpecification.nextSteps as List<StepSpecification<Any?, Any?, *>>
            )
        }
    }

    /**
     * Refuses a singleton step that would never receive or forward its records:
     * - after a step under load, the campaign would never complete: the steps following a singleton receive their
     *   records from a topic and belong to a root DAG, but a minion only executes the first of its root DAGs;
     * - after a step that is not under load, the records would be lost: the minion executing the previous DAG is stopped
     *   as soon as this DAG completes, hence before it executes the singleton.
     *
     * When a singleton not under load directly follows another one, it belongs to the DAG of the proxy step, that
     * receives the records from the topic: there is no transition between DAGs.
     */
    @KTestable
    private fun verifySingletonPlacement(
        scenario: Scenario,
        stepSpecification: StepSpecification<Any?, Any?, *>,
        parentDag: DirectedAcyclicGraph?
    ) {
        val isSingleton = (stepSpecification as? SingletonStepSpecification)?.isReallySingleton == true
        if (isSingleton && parentDag != null
            && (parentDag.isUnderLoad || parentDag.name != stepSpecification.directedAcyclicGraphName)
        ) {
            // The names starting with an underscore are generated, hence unknown to the user.
            val step = stepSpecification.name.takeUnless { it.isBlank() || it.startsWith("_") }?.let { "step '$it'" }
                ?: "step of type ${stepSpecification.type}"
            throw InvalidSpecificationException(
                "The $step of the scenario ${scenario.name} is a singleton and cannot receive the records of the previous step. " +
                        "Place it at the root of the scenario, or use a step that is not a singleton, " +
                        "for example pipe() instead of singletonPipe()"
            )
        }
    }

    @KTestable
    private fun createNewDag(
        dagId: DirectedAcyclicGraphName,
        stepSpecification: StepSpecification<Any?, Any?, *>,
        scenarioSpecification: ConfiguredScenarioSpecification,
        parentDag: DirectedAcyclicGraph?,
        scenario: Scenario
    ): DirectedAcyclicGraph {
        // DAGs holding a singleton step, or descendant of a singleton DAG not under load are considered as singleton.
        val isSingleton = (stepSpecification as? SingletonStepSpecification)?.isReallySingleton == true
                || (parentDag?.isSingleton == true && !parentDag.isUnderLoad)
        val isUnderLoad = dagId in scenarioSpecification.dagsUnderLoad
        // Root DAGs are the one without parent DAG, or being under load with a singleton parent.
        val isRoot = parentDag == null || (isUnderLoad && parentDag.isSingleton)

        return DirectedAcyclicGraph(
            dagId, scenario,
            isRoot = isRoot,
            isSingleton = isSingleton,
            isUnderLoad = isUnderLoad,
            tags = stepSpecification.tags,
            parent = parentDag?.name
        )
    }

    /**
     * Inject relevant dependencies in the step.
     */
    @KTestable
    private fun injectDependencies(step: Step<*, *>) {
        if (step is MinionsKeeperAware) {
            step.minionsKeeper = minionsKeeper
        }
        if (step is RunnerAware) {
            step.runner = runner
        }
    }

    suspend fun convertSingleStep(@Valid context: StepCreationContextImpl<StepSpecification<Any?, Any?, *>>) {
        stepSpecificationConverters
            .firstOrNull {
                try {
                    it.support(context.stepSpecification)
                } catch (e: Exception) {
                    log.error(e) { e.message }
                    false
                }
            }?.let { converter ->
                @Suppress("UNCHECKED_CAST")
                (converter as StepSpecificationConverter<StepSpecification<Any?, Any?, *>>).convert<Any?, Any?>(context)
            }
    }

    @KTestable
    private suspend fun decorateStep(context: StepCreationContextImpl<StepSpecification<Any?, Any?, *>>) {
        context.createdStep?.let {
            // ErrorProcessingStep should not be decorated.
            if (context.createdStep !is ErrorProcessingStep<*, *>) {
                stepSpecificationDecoratorConverters
                    .map { converter ->
                        @Suppress("UNCHECKED_CAST")
                        converter as StepSpecificationDecoratorConverter<StepSpecification<Any?, Any?, *>>
                    }
                    .forEach { converter -> converter.decorate(context) }
            }
        }
    }


    companion object {

        @JvmStatic
        private val log = logger()
    }
}
