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

package io.qalipsis.core.factory.orchestration

import io.micronaut.context.annotation.Requires
import io.qalipsis.api.Executors
import io.qalipsis.api.context.CompletionContext
import io.qalipsis.api.context.ScenarioName
import io.qalipsis.api.context.StepContext
import io.qalipsis.api.context.StepError
import io.qalipsis.api.context.StepName
import io.qalipsis.api.events.EventsPublisher
import io.qalipsis.api.events.LimitedEventsPublisher
import io.qalipsis.api.lang.tryAndLogOrNull
import io.qalipsis.api.logging.LoggerHelper.logger
import io.qalipsis.api.meters.CampaignMeterRegistry
import io.qalipsis.api.meters.Counter
import io.qalipsis.api.meters.Gauge
import io.qalipsis.api.report.CampaignReportLiveStateRegistry
import io.qalipsis.api.report.ReportMessageSeverity
import io.qalipsis.api.runtime.DirectedAcyclicGraph
import io.qalipsis.api.runtime.Minion
import io.qalipsis.api.steps.ErrorProcessingStep
import io.qalipsis.api.steps.Step
import io.qalipsis.api.steps.StepDecorator
import io.qalipsis.api.steps.StepExecutor
import io.qalipsis.api.sync.Latch
import io.qalipsis.api.sync.SuspendedCountLatch
import io.qalipsis.core.annotations.LogInput
import io.qalipsis.core.configuration.ExecutionEnvironments
import io.qalipsis.core.factory.campaign.Campaign
import io.qalipsis.core.factory.campaign.CampaignLifeCycleAware
import io.qalipsis.core.factory.configuration.FactoryConfiguration
import io.qalipsis.core.factory.context.StepContextBuilder
import io.qalipsis.core.factory.context.StepContextImpl
import io.qalipsis.core.factory.context.TailStepContext
import io.qalipsis.core.factory.steps.ReportingStepDecorator
import jakarta.inject.Named
import jakarta.inject.Singleton
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.withContext
import java.time.Duration
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.LongAccumulator
import java.util.concurrent.atomic.LongAdder

/**
 * The Runner is the masterpiece of the factory and drives the minions to execute directed acyclic graphs (aka DAGs)
 * as requested by the head.
 *
 * It creates the Minions and assign them a list of DAGs, which are not directly connected altogether.
 *
 * The DAGs generally have input and output which are connected via messaging to the other
 * DAGs of the same minions running on different factories.
 *
 * The steps are delayed while too many events are waiting for their export. They wait here rather than when logging an
 * event, because [io.qalipsis.api.events.EventsLogger] cannot suspend and would block the threads of the factory.
 *
 * @author Eric Jessé
 */
@Singleton
@Requires(env = [ExecutionEnvironments.FACTORY, ExecutionEnvironments.STANDALONE])
class RunnerImpl(
    @Named(Executors.CAMPAIGN_EXECUTOR_NAME) private val coroutineScope: CoroutineScope,
    private val meterRegistry: CampaignMeterRegistry,
    private val reportLiveStateRegistry: CampaignReportLiveStateRegistry,
    eventsPublishers: Collection<EventsPublisher>,
    private val factoryConfiguration: FactoryConfiguration
) : StepExecutor, Runner, CampaignLifeCycleAware {

    /**
     * When true, the records left unprocessed by an interrupted minion are counted as failed step executions.
     */
    @Volatile
    private var failRecordsOfInterruptedMinions = false

    /**
     * Count of records by step, that could not be processed because their minion was completed before.
     */
    private val recordsDroppedByCompletedMinions = ConcurrentHashMap<StepName, AtomicInteger>()

    @Suppress("NULLABILITY_MISMATCH_BASED_ON_JAVA_ANNOTATIONS")
    private val runningStepsGauges = ConcurrentHashMap<ScenarioName, Gauge>()

    private val executedStepCounters = ConcurrentHashMap<ScenarioName, Counter>()

    private val limitedEventsPublishers = eventsPublishers.filterIsInstance<LimitedEventsPublisher>()

    /**
     * Delays of the steps by scenario, caused by the export of the events.
     */
    private val exportDelays = ConcurrentHashMap<ScenarioName, ExportDelays>()

    private val lostEvents = AtomicLong()

    @Volatile
    private var campaignRunning = false

    init {
        limitedEventsPublishers.forEach { it.onEventsLost(::recordLostEvents) }
    }

    override suspend fun init(campaign: Campaign) {
        failRecordsOfInterruptedMinions = false
        recordsDroppedByCompletedMinions.clear()
        exportDelays.clear()
        lostEvents.set(0)
        campaignRunning = true
    }

    override suspend fun close(campaign: Campaign) {
        campaignRunning = false
        reportEventsExport(campaign)
        runningStepsGauges.clear()
        executedStepCounters.clear()
    }

    override fun failRecordsOfInterruptedMinions() {
        failRecordsOfInterruptedMinions = true
    }

    @LogInput
    override suspend fun run(minion: Minion, dag: DirectedAcyclicGraph) {
        minion.waitForStart()

        val step = dag.rootStep.get()
        val stepContext = StepContextImpl<Unit, Any>(
            input = Channel<Unit>(1).also { it.send(Unit) },
            campaignKey = minion.campaignKey,
            minionId = minion.id,
            scenarioName = dag.scenario.name,
            stepName = step.name
        )

        @Suppress("UNCHECKED_CAST")
        runMinion(minion, step, stepContext)
    }

    @LogInput
    override suspend fun runMinion(
        minion: Minion, rootStep: Step<*, *>, stepContext: StepContext<*, *>,
        completionConsumer: (suspend (stepContext: StepContext<*, *>) -> Unit)?
    ) {
        minion.start()

        log.trace { "Running minion" }
        minion.launch(coroutineScope) {
            log.trace { "Starting the execution of a subtree of tasks for the minion" }
            propagateStepExecution(this, minion, rootStep, stepContext, completionConsumer)
            log.trace { "Execution of the subtree of tasks is completed for the minion" }
        }
    }

    @LogInput
    override suspend fun execute(
        minion: Minion, rootStep: Step<*, *>, stepContext: StepContext<*, *>,
        completionConsumer: (suspend (stepContext: StepContext<*, *>) -> Unit)?
    ): Job? {
        return minion.launch(coroutineScope) {
            propagateStepExecution(this, minion, rootStep, stepContext, completionConsumer)
        }
    }

    override suspend fun complete(minion: Minion, rootStep: Step<*, *>, completionContext: CompletionContext): Job? {
        return minion.launch(coroutineScope) {
            propagatePrematureCompletion(this, completionContext, listOf(rootStep), minion)
        }
    }

    /**
     * Propagate the completion of the minion execution to the [nextSteps] and their successors.
     */
    private suspend fun propagatePrematureCompletion(
        minionScope: CoroutineScope,
        completionContext: CompletionContext,
        nextSteps: Collection<Step<*, *>>,
        minion: Minion
    ) {
        nextSteps.forEach { step ->
            log.trace { "Propagating the minion's completion on step ${step.name} with context $completionContext" }
            minion.launch(minionScope) {
                tryAndLogOrNull(log) {
                    step.complete(completionContext)
                }
                propagatePrematureCompletion(minionScope, completionContext, step.next, minion)
            }
        }
    }

    /**
     * Executes a step and its successors.
     *
     * @param minionScope the [CoroutineScope] to use to execute the [Job] related to the minion
     * @param minion the minion owning the execution workflow
     * @param step step to execute prior to its successors
     * @param stepContext [StepContext] to apply to the execution of [step]
     * @param completionConsumer action to execute after the lately executed step of the tree
     * @param recordsLatch latch counting the jobs processing a record preceding the tail, if any
     */
    private suspend fun propagateStepExecution(
        minionScope: CoroutineScope,
        minion: Minion,
        step: Step<*, *>,
        stepContext: StepContext<*, *>,
        completionConsumer: (suspend (stepContext: StepContext<*, *>) -> Unit)?,
        recordsLatch: SuspendedCountLatch? = null
    ) {
        log.trace { "Executing step ${step.name} with context $stepContext" }
        var latchForExternalCompletion: Latch? = null
        var outputConsumptionRefused = false
        if (step.next.isEmpty() && completionConsumer != null) {
            // If the step is the latest one of the chain and a completion operation is provided, the output channel
            // is provided to completion operation.
            log.trace { "Launching the completionConsumer for the latest step of the graph ${step.name}" }
            latchForExternalCompletion = Latch(true, "step-execution-propagation")
            minion.launch(minionScope, countLatch = recordsLatch) {
                latchForExternalCompletion.await() // Blocks the execution of the completion block until the step is really executed.
                completionConsumer(stepContext)
            }
        } else if (step.next.isNotEmpty()) {
            // The output of the context is consumed asynchronously to release the current coroutine and let the step execute.
            outputConsumptionRefused = minion.launch(minionScope, countLatch = recordsLatch) {
                consumeOutputAndExecuteNextSteps(minionScope, minion, step.next, stepContext, completionConsumer, recordsLatch)
            } == null
        }

        executeSingleStep(minion, step, stepContext)
        if (outputConsumptionRefused) {
            (stepContext as? StepContextImpl<*, *>)?.pendingOutputRecordsCount?.takeIf { it > 0 }?.let { pending ->
                step.next.forEach { reportUnprocessedRecords(minion, it, stepContext, pending.toInt()) }
            }
        }

        // Once the execution is done - successfully or not - and the tail is received, we notify the step
        // with the completion of the minion workflow at its level.
        if (stepContext.isTail) {
            log.trace { "Propagating the completion of the step ${step.name} for minion ${stepContext.minionId} from context $stepContext" }
            step.complete(stepContext.equivalentCompletionContext)
        }
        latchForExternalCompletion?.release()
    }

    /**
     * Consumes the records from the output of [stepContext] and starts the [Job]s to execute the successor steps
     * for each record.
     *
     * The records of a context are processed concurrently, but the tail has to remain the latest record of the
     * minion reaching the next steps, because its processing completes the steps and eventually the minion: the
     * processing of the tail only starts once all the jobs processing the records preceding it are complete.
     *
     * @param minionScope the [CoroutineScope] to use to execute the [Job] related to the minion
     * @param minion the minion owning the execution workflow
     * @param nextSteps successors to make consume the output of [stepContext] and execute each of its records
     * @param stepContext [StepContext] to apply to the execution of [step]
     * @param completionConsumer action to execute after the lately executed step of the tree
     * @param recordsLatch latch counting the jobs processing a record preceding the tail, if any
     */
    private suspend fun consumeOutputAndExecuteNextSteps(
        minionScope: CoroutineScope,
        minion: Minion,
        nextSteps: Collection<Step<*, *>>,
        stepContext: StepContext<*, *>,
        completionConsumer: (suspend (stepContext: StepContext<*, *>) -> Unit)?,
        recordsLatch: SuspendedCountLatch?
    ) {
        log.trace { "Starting the coroutine to consume output and execute next steps of step ${stepContext.stepName} with context $stepContext" }

        var propagatedTail = false
        // Latch of the records preceding the tail, only created when the context is not already one of them,
        // since the step might generate several records, then a tail (and flag its context accordingly meanwhile).
        var recordsBeforeTailLatch: SuspendedCountLatch? = null
        try {
            (stepContext as? StepContextImpl<*, *>)?.consume { outputRecord ->
                // Mark that the tail is already propagated to the next steps.
                propagatedTail = propagatedTail || outputRecord.isTail
                val outputRecordLatch = when {
                    outputRecord.isTail || recordsLatch != null -> recordsLatch
                    else -> recordsBeforeTailLatch ?: SuspendedCountLatch().also { recordsBeforeTailLatch = it }
                }
                val precedingRecordsLatch = recordsBeforeTailLatch.takeIf { outputRecord.isTail }
                nextSteps.forEach { nextStep ->
                    // Each next step is executed in its individual coroutine and with a dedicated context.
                    @Suppress("UNCHECKED_CAST")
                    val nextContext = StepContextBuilder.next<Any?, Any?, Any?>(
                        outputRecord.value,
                        stepContext as StepContext<Any?, Any?>,
                        nextStep.name
                    )
                    nextContext.isTail = outputRecord.isTail
                    launchNextStep(
                        minionScope, minion, nextStep, nextContext, completionConsumer, outputRecordLatch, precedingRecordsLatch
                    )
                }
            }
        } catch (e: CancellationException) {
            // The records generated but not consumed yet are left unprocessed.
            (stepContext as? StepContextImpl<*, *>)?.pendingOutputRecordsCount?.takeIf { it > 0 }?.let { pending ->
                nextSteps.forEach { reportUnprocessedRecords(minion, it, stepContext, pending.toInt()) }
            }
            throw e
        }

        // The contexts derived from the current one, now completely executed, are tails when it is, and should then
        // follow its other records.
        val precedingRecordsLatch = recordsBeforeTailLatch.takeIf { stepContext.isTail }
        if (stepContext.isExhausted) {
            log.trace { "The context is exhausted" }
            nextSteps.forEach { nextStep ->
                val nextContext = StepContextBuilder.next(stepContext, nextStep.name)
                launchNextStep(
                    minionScope, minion, nextStep, nextContext, completionConsumer, recordsLatch, precedingRecordsLatch
                )
            }
        } else if (!stepContext.generatedOutput) {
            log.trace { "The context $stepContext generated no output" }
            // If the execution workflow is interrupted because of lack of data, the optional completion consumer
            // is executed.
            if (completionConsumer != null) {
                log.trace { "Executing the completion consumer" }
                minion.launch(minionScope, countLatch = recordsLatch) {
                    completionConsumer(stepContext)
                }
            }
        }

        // Propagate the dummy tail to ensure that the completion of the minion is performed.
        if (stepContext.isTail && !stepContext.isExhausted && !propagatedTail && nextSteps.isNotEmpty()) {
            (stepContext as? StepContextImpl<*, *>)?.run {
                // We have to ensure that the jobs to complete that step and its descendants are executed after
                // the ones that consume all the generated outputs, in order to avoid race concurrency.
                log.trace { "Waiting for all the generated records during the iteration to be generated" }
                awaitEmptyOutput()
            }

            log.trace { "Propagating completion for minion ${stepContext.minionId} from context $stepContext" }
            val tailContext = TailStepContext(stepContext)
            nextSteps.forEach { nextStep ->
                launchNextStep(
                    minionScope, minion, nextStep, tailContext.copy(stepName = nextStep.name), completionConsumer,
                    recordsLatch, precedingRecordsLatch
                )
            }
        }
    }

    /**
     * Launches the [Job] executing [nextStep] and its successors with [nextContext], once the jobs counted by
     * [precedingRecordsLatch] are complete.
     *
     * @param recordsLatch latch counting the jobs processing a record preceding the tail, if any
     * @param precedingRecordsLatch latch counting the jobs processing the records preceding [nextContext] as tail
     */
    private suspend fun launchNextStep(
        minionScope: CoroutineScope,
        minion: Minion,
        nextStep: Step<*, *>,
        nextContext: StepContext<*, *>,
        completionConsumer: (suspend (stepContext: StepContext<*, *>) -> Unit)?,
        recordsLatch: SuspendedCountLatch?,
        precedingRecordsLatch: SuspendedCountLatch?
    ) {
        val job = minion.launch(minionScope, countLatch = recordsLatch) {
            var processing = false
            try {
                precedingRecordsLatch?.let {
                    log.trace { "Waiting for the records preceding the tail to be processed before executing the step ${nextStep.name}" }
                    it.await()
                }
                log.trace { "Launching the coroutine for the next step ${nextStep.name}" }
                processing = true
                propagateStepExecution(minionScope, minion, nextStep, nextContext, completionConsumer, recordsLatch)
            } catch (e: CancellationException) {
                if (!processing) {
                    reportUnprocessedRecords(minion, nextStep, nextContext, 1)
                }
                throw e
            }
        }
        if (job == null) {
            reportUnprocessedRecords(minion, nextStep, nextContext, 1)
        }
    }

    /**
     * Reports [count] records of [context] that [step] could not process because [minion] was stopped:
     * - when the minion completed while the records were still in progress, an error is attached to the step,
     *   making the campaign fail;
     * - when the minion was interrupted and [failRecordsOfInterruptedMinions] was called, the records are counted as
     *   failed executions of the step;
     * - otherwise, the minion was deliberately interrupted and the records are ignored.
     *
     * Only the records of steps visible in the report and actually to execute are considered.
     */
    private suspend fun reportUnprocessedRecords(minion: Minion, step: Step<*, *>, context: StepContext<*, *>, count: Int) {
        if (count <= 0 || context is TailStepContext || context.isExhausted || !isReportedStep(step)) {
            return
        }
        withContext(NonCancellable) {
            when {
                (minion as? MinionImpl)?.isInterrupted == false -> {
                    val droppedRecords = recordsDroppedByCompletedMinions.computeIfAbsent(step.name) { AtomicInteger() }
                        .addAndGet(count)
                    log.error { "$droppedRecords record(s) could not be processed by the step ${step.name}, because their minion completed before" }
                    reportLiveStateRegistry.put(
                        context.campaignKey,
                        context.scenarioName,
                        step.name,
                        ReportMessageSeverity.ERROR,
                        "$DROPPED_RECORDS_MESSAGE_ID_PREFIX${step.name}",
                        "$droppedRecords record(s) could not be processed, because their minion completed before"
                    )
                }

                failRecordsOfInterruptedMinions -> reportLiveStateRegistry.recordFailedStepExecution(
                    context.campaignKey,
                    context.scenarioName,
                    step.name,
                    count
                )

                else -> log.trace { "$count record(s) not processed by the step ${step.name}, because their minion was interrupted" }
            }
        }
    }

    /**
     * Executes a single step and monitors its execution.
     */
    private suspend fun executeSingleStep(
        minion: Minion,
        step: Step<*, *>,
        stepContext: StepContext<*, *>
    ) {
        if (stepContext !is TailStepContext) {
            if (!stepContext.isExhausted || isErrorProcessingStep(step)) {
                val scenarioName = stepContext.scenarioName
                val gauge = runningStepsGauges.computeIfAbsent(scenarioName) { scenario ->
                    meterRegistry.gauge(
                        scenarioName = scenario,
                        stepName = "",
                        name = "_running-steps",
                        tags = mapOf("scenario" to scenario),
                    )
                }
                gauge.increment()
                try {
                    awaitEventsExport(minion, step, stepContext)
                    log.trace { "Performing the execution of the step..." }
                    executeStep(minion, step as Step<Any?, Any?>, stepContext as StepContext<Any?, Any?>)
                } catch (t: Throwable) {
                    stepContext.addError(StepError(t))
                    stepContext.isExhausted = true
                    if (log.isTraceEnabled) {
                        log.debug(t) { "Step completed with an exception, the context is marked as exhausted: ${t.message}" }
                    } else {
                        log.debug { "Step completed with an exception, the context is marked as exhausted: ${t.message}" }
                    }
                } finally {
                    gauge.decrement()
                    executedStepCounters.computeIfAbsent(scenarioName) { scenario ->
                        meterRegistry.counter(
                            scenarioName = scenario,
                            stepName = "",
                            name = "executed-steps",
                            tags = mapOf("scenario" to scenario),
                        )
                    }.increment()
                }
            } else {
                log.trace { "The step will not be executed on minion because the context is exhausted and the step cannot process it" }
            }
        }

        // Once the step was executed, the context can be closed since it is no longer used.
        stepContext.close()
    }

    /**
     * Delays the execution of [step] while too many events are waiting for their export.
     */
    private suspend fun awaitEventsExport(minion: Minion, step: Step<*, *>, stepContext: StepContext<*, *>) {
        if (limitedEventsPublishers.all { it.hasCapacity }) {
            return
        }
        val start = System.nanoTime()
        try {
            limitedEventsPublishers.forEach { it.awaitCapacity() }
        } catch (e: CancellationException) {
            reportUnprocessedRecords(minion, step, stepContext, 1)
            throw e
        } finally {
            recordExportDelay(stepContext.scenarioName, Duration.ofNanos(System.nanoTime() - start))
        }
    }

    private fun recordExportDelay(scenarioName: ScenarioName, delay: Duration) {
        exportDelays.computeIfAbsent(scenarioName) {
            log.warn { "The events are not exported fast enough, the steps of the scenario $scenarioName are slowed down" }
            ExportDelays()
        }.record(delay)
        meterRegistry.timer(
            scenarioName = scenarioName,
            stepName = "",
            name = EXPORT_DELAY_TIMER_NAME,
            tags = mapOf("scenario" to scenarioName)
        ).record(delay)
    }

    private fun recordLostEvents(count: Int) {
        if (campaignRunning) {
            lostEvents.addAndGet(count.toLong())
            meterRegistry.counter(scenarioName = "", stepName = "", name = LOST_EVENTS_COUNTER_NAME)
                .increment(count.toDouble())
        }
    }

    /**
     * Tells in the report of [campaign] whether the export of the events reduced the load or lost events.
     */
    private suspend fun reportEventsExport(campaign: Campaign) {
        val zone = factoryConfiguration.zone?.takeIf { it.isNotBlank() }?.let { " in the zone $it" }.orEmpty()
        exportDelays.forEach { (scenarioName, delays) ->
            // Not a warning, because it would make the process fail when the campaign is started automatically.
            reportEventsExport(
                campaign, scenarioName, ReportMessageSeverity.INFO,
                "The load was reduced by a factory$zone, because the events were not exported fast enough: " +
                        "${delays.count} steps were delayed, by ${delays.mean.toMillis()} ms on average " +
                        "and at most ${delays.max.toMillis()} ms"
            )
        }
        lostEvents.get().takeIf { it > 0 }?.let { count ->
            campaign.assignments.map { it.scenarioName }.distinct().forEach { scenarioName ->
                reportEventsExport(
                    campaign, scenarioName, ReportMessageSeverity.WARN,
                    "$count events of the campaign could not be exported by a factory$zone and are lost"
                )
            }
        }
    }

    private suspend fun reportEventsExport(
        campaign: Campaign,
        scenarioName: ScenarioName,
        severity: ReportMessageSeverity,
        message: String
    ) {
        // The ID is generated, because several factories might report on the same scenario and the IDs of the nodes
        // are too long to be part of it.
        reportLiveStateRegistry.put(campaign.campaignKey, scenarioName, "", severity, message)
    }

    private fun isReportedStep(step: Step<*, *>): Boolean = when (step) {
        is ReportingStepDecorator<*, *> -> true
        is StepDecorator<*, *> -> isReportedStep(step.decorated)
        else -> false
    }

    private fun isErrorProcessingStep(step: Step<*, *>): Boolean {
        return if (step is StepDecorator<*, *>) {
            isErrorProcessingStep(step.decorated)
        } else {
            step is ErrorProcessingStep
        }
    }

    /**
     * Statistics of the delays of the steps, caused by the export of the events.
     */
    private class ExportDelays {

        private val counter = LongAdder()

        private val totalNanos = LongAdder()

        private val maxNanos = LongAccumulator(Math::max, 0)

        val count: Long
            get() = counter.sum()

        val mean: Duration
            get() = Duration.ofNanos(totalNanos.sum() / count.coerceAtLeast(1))

        val max: Duration
            get() = Duration.ofNanos(maxNanos.get())

        fun record(delay: Duration) {
            counter.increment()
            totalNanos.add(delay.toNanos())
            maxNanos.accumulate(delay.toNanos())
        }
    }

    companion object {

        private const val EXPORT_DELAY_TIMER_NAME = "_events-export-wait"

        private const val LOST_EVENTS_COUNTER_NAME = "_events-export-lost"

        private const val DROPPED_RECORDS_MESSAGE_ID_PREFIX = "dropped-records-"

        @JvmStatic
        private val log = logger()
    }
}
