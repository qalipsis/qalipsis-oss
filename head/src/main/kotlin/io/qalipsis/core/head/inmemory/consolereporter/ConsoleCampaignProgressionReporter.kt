/*
 * QALIPSIS
 * Copyright (C) 2023 AERIS IT Solutions GmbH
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

package io.qalipsis.core.head.inmemory.consolereporter

import ch.qos.logback.classic.LoggerContext
import ch.qos.logback.core.ConsoleAppender
import com.varabyte.kotter.foundation.firstSuccess
import com.varabyte.kotter.foundation.runUntilSignal
import com.varabyte.kotter.foundation.session
import com.varabyte.kotter.foundation.timer.addTimer
import com.varabyte.kotter.runtime.terminal.Terminal
import com.varabyte.kotter.runtime.terminal.TerminalSize
import com.varabyte.kotter.runtime.terminal.inmemory.InMemoryTerminal
import com.varabyte.kotter.terminal.system.SystemTerminal
import com.varabyte.kotter.terminal.virtual.VirtualTerminal
import io.aerisconsulting.catadioptre.KTestable
import io.micronaut.context.annotation.Requirements
import io.micronaut.context.annotation.Requires
import io.micronaut.core.order.Ordered
import io.qalipsis.api.context.CampaignKey
import io.qalipsis.api.context.ScenarioName
import io.qalipsis.api.context.StepName
import io.qalipsis.api.logging.LoggerHelper.logger
import io.qalipsis.api.report.ReportMessageSeverity
import io.qalipsis.api.sync.Latch
import io.qalipsis.core.campaigns.RunningCampaign
import io.qalipsis.core.configuration.ExecutionEnvironments
import io.qalipsis.core.head.hook.CampaignHook
import io.qalipsis.core.head.model.CampaignConfiguration
import io.qalipsis.core.lifetime.ProcessBlocker
import jakarta.annotation.PreDestroy
import jakarta.inject.Singleton
import kotlinx.coroutines.future.await
import kotlinx.coroutines.withTimeoutOrNull
import org.slf4j.LoggerFactory
import java.time.Instant
import java.util.concurrent.CompletableFuture
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
import kotlin.concurrent.thread
import kotlin.time.Duration.Companion.seconds

@Singleton
@Requirements(
    Requires(env = [ExecutionEnvironments.STANDALONE]),
    Requires(env = [ExecutionEnvironments.AUTOSTART]),
    Requires(property = "report.export.console-live.enabled", defaultValue = "false", value = "true")
)
class ConsoleCampaignProgressionReporter(
    private val consoleMeterReporter: ConsoleMeterReporter
) : CampaignHook, ProcessBlocker {

    private lateinit var campaignState: CampaignState

    private lateinit var campaignCompletion: CompletableFuture<Unit>

    /**
     * Completed when the thread rendering the live progression is over.
     */
    @KTestable
    private var renderingCompletion: CompletableFuture<Unit>? = null

    /**
     * Console appender disabled while the live progression is displayed, to restart once the campaign is over.
     */
    @KTestable
    private val consoleAppender = AtomicReference<ConsoleAppender<*>?>()

    private val processBlocker = Latch(false)

    /**
     * The hook is executed after all the others, so that the console logging is only disabled once the campaign
     * passed all the checks: when a campaign is refused, the reason remains visible in the console.
     */
    override fun getOrder() = Ordered.LOWEST_PRECEDENCE

    override suspend fun join() {
        processBlocker.await()
    }

    /**
     * Stops the live rendering and restores the console logging when the process stops, whatever the state of
     * the campaign.
     */
    @PreDestroy
    override fun cancel() {
        processBlocker.cancel()
        stopRendering()
        restoreLogbackConsoleAppender()
    }

    override suspend fun preCreate(campaignConfiguration: CampaignConfiguration, runningCampaign: RunningCampaign) {
        defaultTerminal()?.let { terminal ->
            // Initializes the states of the campaign and scenarios.
            campaignState = CampaignState(runningCampaign.key)
            runningCampaign.scenarios.forEach { (scenarioName, scenarioConfiguration) ->
                campaignState.progressionState.scheduledMinions.addAndGet(scenarioConfiguration.minionsCount)
                campaignState.scenarios[scenarioName] = ScenarioState(scenarioName).also {
                    it.progressionState.scheduledMinions.set(scenarioConfiguration.minionsCount)
                }
            }

            consoleAppender.set(disableLogbackConsoleAppender())
            val consoleRenderer = ConsoleRenderer(campaignState, consoleMeterReporter)
            campaignCompletion = CompletableFuture()
            val renderingCompletion = CompletableFuture<Unit>().also { this.renderingCompletion = it }

            thread(name = "console-live-reporter", isDaemon = false) {
                try {
                    session(clearTerminal = false, terminal = terminal) {
                        section {
                            consoleRenderer.render(this, renderWidth(this.width))
                        }.runUntilSignal {
                            addTimer(1.seconds, repeat = true) {
                                rerender()
                                if (campaignCompletion.isDone) {
                                    log.info { "Stopping the rendering of the live in the console" }
                                    repeat = false
                                    signal()
                                }
                            }
                        }
                    }
                } finally {
                    renderingCompletion.complete(Unit)
                }
            }
        } ?: run { log.warn { "Cannot create the console renderer, no terminal available" } }
    }

    /**
     * Creates the terminal for the rendering, first trying to use the system terminal, or a virtual terminal when not possible.
     */
    private fun defaultTerminal(): Terminal? {
        return runCatching {
            listOf(
                { SystemTerminal() },
                {
                    VirtualTerminal.create(
                        title = "QALIPSIS",
                        fontSize = 11,
                        terminalSize = TerminalSize(WIDTH, 50)
                    )
                },
                { InMemoryTerminal() }
            ).firstSuccess()
        }.getOrNull()
    }

    /**
     * Disables the console appender to avoid having all the exceptions listed in the console.
     */
    private fun disableLogbackConsoleAppender(): ConsoleAppender<*>? {
        log.warn { "Disabling the console logging in order to display the live report" }
        val loggerContext = (LoggerFactory.getILoggerFactory() as LoggerContext)
        val consoleAppender = loggerContext.getLogger("ROOT").getAppender("console") as? ConsoleAppender<*>
        consoleAppender?.stop()
        return consoleAppender
    }

    override suspend fun preSchedule(
        campaignConfiguration: CampaignConfiguration,
        runningCampaign: RunningCampaign
    ) = Unit

    /**
     * Called once the campaign is over, whatever its result: lets the live rendering display the final state,
     * then restores the console logging.
     */
    override suspend fun afterStop(campaignKey: CampaignKey) {
        try {
            stopRendering()
            renderingCompletion?.let { withTimeoutOrNull(RENDERING_STOP_TIMEOUT) { it.await() } }
        } finally {
            restoreLogbackConsoleAppender()
        }
    }

    /**
     * Restarts the console appender disabled at the beginning of the campaign, if any.
     */
    private fun restoreLogbackConsoleAppender() {
        consoleAppender.getAndSet(null)?.let { appender ->
            appender.start()
            log.info { "The console logging is enabled again" }
        }
    }

    private fun stopRendering() {
        if (::campaignCompletion.isInitialized) {
            stop()
        }
    }

    override suspend fun preStart(runningCampaign: RunningCampaign) {
        if (runningCampaign.hardTimeoutSec > 0) {
            campaignState.timeout.set(Instant.ofEpochSecond(runningCampaign.hardTimeoutSec))
        } else if (runningCampaign.softTimeoutSec > 0) {
            campaignState.timeout.set(Instant.ofEpochSecond(runningCampaign.softTimeoutSec))
        }
    }

    fun start(scenarioName: ScenarioName) {
        campaignState.start.compareAndSet(null, Instant.now())
    }

    fun recordStartedMinion(scenarioName: ScenarioName, count: Int) {
        campaignState.progressionState.startedMinions.addAndGet(count)
        campaignState.scenarios[scenarioName]?.progressionState?.startedMinions?.addAndGet(count)
    }

    fun recordCompletedMinion(scenarioName: ScenarioName, count: Int) {
        campaignState.progressionState.completedMinions.addAndGet(count)
        campaignState.scenarios[scenarioName]?.progressionState?.completedMinions?.addAndGet(count)
    }

    suspend fun recordSuccessfulStepInitialization(
        campaignKey: CampaignKey,
        scenarioName: ScenarioName,
        stepName: StepName
    ) {
        if (!stepName.startsWith("__")) { // If the step is not technical.
            campaignState.scenarios[scenarioName]?.also { scenario ->
                scenario.stepInitializationOrder += stepName
                scenario.steps.computeIfAbsent(stepName) { StepState(stepName) }.failedInitialization.set(false)
            }
        }
    }

    suspend fun recordFailedStepInitialization(
        campaignKey: CampaignKey,
        scenarioName: ScenarioName,
        stepName: StepName,
        cause: Throwable?
    ) {
        campaignState.scenarios[scenarioName]?.also { scenario ->
            scenario.stepInitializationOrder += stepName
            scenario.failedInitialization.set(true)
            scenario.reportableErrors.incrementAndGet()
            if (!stepName.startsWith("__")) { // If the step is not technical.
                scenario.steps.computeIfAbsent(stepName) { StepState(stepName) }.let { step ->
                    step.failedInitialization.set(true)
                    cause?.message?.let {
                        step.messages["_init_$stepName"] =
                            ExecutionMessage("_init_$stepName", ReportMessageSeverity.ERROR, it)
                    }
                }
            } else {
                cause?.message?.let { scenario.messages.add(ExecutionMessage("", ReportMessageSeverity.ERROR, it)) }
            }
        }
    }

    fun recordSuccessfulStepExecution(
        scenarioName: ScenarioName,
        stepName: StepName,
        count: Int
    ) {
        if (!stepName.startsWith("__")) { // If the step is not technical.
            campaignState.progressionState.successfulSteps.addAndGet(count)
            campaignState.scenarios[scenarioName]?.also { scenario ->
                scenario.progressionState.successfulSteps.addAndGet(count)
                scenario.steps.computeIfAbsent(stepName) { StepState(stepName) }.successfulExecutions.addAndGet(
                    count
                )
            }
        }
    }

    fun recordFailedStepExecution(
        scenarioName: ScenarioName,
        stepName: StepName,
        count: Int,
        cause: Throwable?
    ) {
        campaignState.scenarios[scenarioName]?.also { scenario ->
            scenario.reportableErrors.addAndGet(count)
            if (!stepName.startsWith("__")) { // If the step is not technical.
                campaignState.progressionState.failedSteps.addAndGet(count)
                scenario.progressionState.failedSteps.addAndGet(count)
                scenario.steps.computeIfAbsent(stepName) { StepState(stepName) }.let { step ->
                    step.failedExecutions.addAndGet(count)
                    cause?.javaClass?.let { causeType ->
                        step.errorsByType.computeIfAbsent(causeType) { AtomicInteger() }.addAndGet(count)
                    }
                }
            } else {
                cause?.javaClass?.let { causeType ->
                    scenario.errorsByType.computeIfAbsent(causeType) { AtomicInteger() }.addAndGet(count)
                }
            }
        }
    }

    fun attachMessage(
        scenarioName: ScenarioName,
        stepName: StepName,
        severity: ReportMessageSeverity,
        messageId: String,
        message: String
    ) {
        campaignState.scenarios[scenarioName]?.also { scenario ->
            if (severity == ReportMessageSeverity.ERROR) {
                scenario.reportableErrors.incrementAndGet()
            } else if (severity == ReportMessageSeverity.WARN) {
                scenario.reportableWarnings.incrementAndGet()
            }
            if (stepName.isBlank()) {
                scenario.messages += ExecutionMessage(messageId, severity, message)
            } else {
                scenario.steps.computeIfAbsent(stepName) { StepState(stepName) }.let { step ->
                    step.messages[messageId] = ExecutionMessage(messageId, severity, message)
                }
            }
        }
    }

    fun detachMessage(
        scenarioName: ScenarioName,
        stepName: StepName,
        messageId: Any
    ) {
        campaignState.scenarios[scenarioName]?.also { scenario ->
            scenario.steps[stepName]?.messages?.remove("$messageId")?.let { message ->
                if (message.severity == ReportMessageSeverity.ERROR) {
                    scenario.reportableErrors.decrementAndGet()
                } else if (message.severity == ReportMessageSeverity.WARN) {
                    scenario.reportableWarnings.decrementAndGet()
                }
            }
        }
    }

    fun complete(scenarioName: ScenarioName) {
        campaignState.scenarios[scenarioName]?.end?.set(Instant.now())
    }

    fun stop() {
        campaignState.end.compareAndSet(null, Instant.now())
        campaignCompletion.complete(Unit)
    }


    internal companion object {

        const val WIDTH = 120

        /**
         * Maximal time to wait for the live rendering to display the final state, before restoring the console logging.
         */
        val RENDERING_STOP_TIMEOUT = 5.seconds

        /**
         * Provides the width to render the report into a terminal of [terminalWidth].
         *
         * The terminals without display, such as the [InMemoryTerminal] used when the process runs without TTY,
         * have an unbounded width, which would generate lines of billions of characters.
         */
        fun renderWidth(terminalWidth: Int) =
            if (terminalWidth == TerminalSize.Unbounded.width) WIDTH else terminalWidth.coerceAtLeast(WIDTH)

        private val log = logger()
    }
}