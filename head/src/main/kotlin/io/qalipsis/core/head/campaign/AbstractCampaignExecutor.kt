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

package io.qalipsis.core.head.campaign

import io.aerisconsulting.catadioptre.KTestable
import io.qalipsis.api.context.CampaignKey
import io.qalipsis.api.context.ScenarioName
import io.qalipsis.api.coroutines.contextualLaunch
import io.qalipsis.api.lang.tryAndLog
import io.qalipsis.api.lang.tryAndLogOrNull
import io.qalipsis.api.logging.LoggerHelper.logger
import io.qalipsis.api.report.ExecutionStatus
import io.qalipsis.core.annotations.LogInput
import io.qalipsis.core.annotations.LogInputAndOutput
import io.qalipsis.core.campaigns.RunningCampaign
import io.qalipsis.core.campaigns.ScenarioSummary
import io.qalipsis.core.configuration.AbortRunningCampaign
import io.qalipsis.core.directives.CampaignManagementDirective
import io.qalipsis.core.feedbacks.CampaignManagementFeedback
import io.qalipsis.core.feedbacks.CampaignTimeoutFeedback
import io.qalipsis.core.feedbacks.Feedback
import io.qalipsis.core.head.campaign.states.CampaignExecutionContext
import io.qalipsis.core.head.campaign.states.CampaignExecutionState
import io.qalipsis.core.head.campaign.states.CompletionState
import io.qalipsis.core.head.communication.FeedbackListener
import io.qalipsis.core.head.communication.HeadChannel
import io.qalipsis.core.head.factory.FactoryService
import io.qalipsis.core.head.hook.CampaignHook
import io.qalipsis.core.head.lock.LockProvider
import io.qalipsis.core.head.model.CampaignConfiguration
import io.qalipsis.core.head.model.Factory
import io.qalipsis.core.head.orchestration.CampaignReportStateKeeper
import kotlinx.coroutines.CoroutineScope
import org.slf4j.event.Level
import java.time.Instant
import jakarta.validation.constraints.NotBlank

/**
 * Service in charge of keeping track of the campaigns executions across the whole cluster.
 *
 * @author Eric Jessé
 */
abstract class AbstractCampaignExecutor<C : CampaignExecutionContext>(
    private val headChannel: HeadChannel,
    private val factoryService: FactoryService,
    private val campaignService: CampaignService,
    private val campaignReportStateKeeper: CampaignReportStateKeeper,
    private val coroutineScope: CoroutineScope,
    private val campaignExecutionContext: C,
    private val campaignConstraintsProvider: CampaignConstraintsProvider,
    private val campaignHooks: Collection<CampaignHook>,
    private val lockProvider: LockProvider,
    private val channelNameFactory: ChannelNameFactory,
    private val scenarioVerifiers: Collection<CampaignScenarioVerifier> = emptyList()
) : CampaignExecutor, FeedbackListener<Feedback> {

    override fun accept(feedback: Feedback): Boolean {
        return feedback is CampaignManagementFeedback
    }

    @LogInput
    override suspend fun notify(feedback: Feedback) {
        tryAndLog(log) {
            feedback as CampaignManagementFeedback
            lockProvider.withLock(feedback.campaignKey) {
                val sourceCampaignState = requireNotNull(
                    get(
                        feedback.tenant,
                        feedback.campaignKey
                    )
                ) { "The campaign ${feedback.campaignKey} is not running" }
                log.trace { "Processing $feedback on $sourceCampaignState" }
                if (!sourceCampaignState.isEmittedByCampaignFactory(feedback)) {
                    log.warn {
                        "Ignoring the feedback ${feedback::class.simpleName} for the campaign ${feedback.campaignKey}, " +
                                "since ${feedback.nodeId} is not a factory of the campaign in the tenant ${feedback.tenant}"
                    }
                } else if (feedback is CampaignTimeoutFeedback) {
                    timeoutAbort(feedback.tenant, feedback.campaignKey, feedback.hard, sourceCampaignState)
                } else {
                    val campaignState = sourceCampaignState.process(feedback)
                    log.trace { "New campaign state $campaignState" }
                    campaignState.inject(campaignExecutionContext)
                    val directives = campaignState.init()
                    set(campaignState)
                    directives.forEach {
                        (it as? CampaignManagementDirective)?.tenant = feedback.tenant
                        headChannel.publishDirective(it)
                    }
                }
            }
        }
    }

    override suspend fun start(
        tenant: String,
        configurer: String,
        configuration: CampaignConfiguration,
    ): RunningCampaign {
        val selectedScenarios = configuration.scenarios.keys
        val scenarios = factoryService.getActiveScenarios(tenant, selectedScenarios).distinctBy { it.name }
        log.trace { "Found unique scenarios: $scenarios" }
        val missingScenarios = selectedScenarios - scenarios.map { it.name }.toSet()
        require(missingScenarios.isEmpty()) { "The scenarios ${missingScenarios.joinToString()} were not found or are not currently supported by healthy factories" }

        val runningCampaign = campaignService.create(tenant, configurer, configuration)
        try {
            val factories = factoryService.getAvailableFactoriesForScenarios(tenant, selectedScenarios)
            coroutineScope.contextualLaunch {
                try {
                    val (verifiedScenarios, verifiedFactories) = verify(tenant, configuration, scenarios, factories)
                    prepareAndExecute(runningCampaign, verifiedFactories, configuration, tenant, selectedScenarios, verifiedScenarios)
                } catch (e: Exception) {
                    log.error(e) { "An error occurred while preparing the campaign ${runningCampaign.key} to start" }
                    campaignReportStateKeeper.complete(runningCampaign.key, ExecutionStatus.FAILED, e.message)
                    campaignService.close(tenant, runningCampaign.key, ExecutionStatus.FAILED, e.message)
                    // The campaign never reached the state machine, hence the hooks have to release the resources
                    // they booked at its creation.
                    campaignHooks.forEach { hook -> tryAndLogOrNull(log) { hook.afterStop(runningCampaign.key) } }
                    throw e
                }
            }
        } catch (e: Exception) {
            log.error(e) { "An error occurred while preparing the campaign ${runningCampaign.key} to start" }
            tryAndLogOrNull(log) {
                campaignReportStateKeeper.complete(runningCampaign.key, ExecutionStatus.FAILED, e.message)
                campaignService.close(tenant, runningCampaign.key, ExecutionStatus.FAILED, e.message)
            }
            campaignHooks.forEach { hook -> tryAndLogOrNull(log) { hook.afterStop(runningCampaign.key) } }
            throw e
        }
        return runningCampaign
    }

    /**
     * Builds the scenarios that could not be verified before, with the configuration of the campaign: their workflow
     * is only known then, and so are the factories able to execute them.
     */
    @KTestable
    private suspend fun verify(
        tenant: String,
        configuration: CampaignConfiguration,
        scenarios: List<ScenarioSummary>,
        factories: Collection<Factory>
    ): Pair<List<ScenarioSummary>, Collection<Factory>> {
        // Only the editions supporting the upload of scenarios can have scenarios to verify, and verifiers.
        if (scenarioVerifiers.isEmpty() || scenarios.all { it.verified }) {
            return scenarios to factories
        }
        val verifiedScenarios = scenarioVerifiers.fold(scenarios) { verified, verifier ->
            verifier.verify(tenant, configuration, verified)
        }
        val unverifiedScenarios = verifiedScenarios.filterNot { it.verified }.map { it.name }
        require(unverifiedScenarios.isEmpty()) { "The scenarios ${unverifiedScenarios.joinToString()} could not be verified" }
        return verifiedScenarios to factoryService.getAvailableFactoriesForScenarios(tenant, configuration.scenarios.keys)
    }

    private suspend fun prepareAndExecute(
        runningCampaign: RunningCampaign,
        factories: Collection<Factory>,
        configuration: CampaignConfiguration,
        tenant: String,
        selectedScenarios: Set<@NotBlank ScenarioName>,
        scenarios: List<ScenarioSummary>,
    ) {
        campaignService.prepare(tenant, runningCampaign.key)
        runningCampaign.broadcastChannel = channelNameFactory.getBroadcastChannelName(campaign = runningCampaign)
        runningCampaign.feedbackChannel = channelNameFactory.getFeedbackChannelName(campaign = runningCampaign)
        headChannel.subscribeFeedback(runningCampaign.feedbackChannel)

        val start = Instant.now()
        val defaultCampaignConfiguration = campaignConstraintsProvider.supply(tenant)

        val (softTimeout, hardTimeout) = if (configuration.hardTimeout == true) {
            null to (start + configuration.timeout?.coerceAtMost(defaultCampaignConfiguration.validation.maxExecutionDuration))
        } else {
            configuration.timeout?.let { start + it } to (start + defaultCampaignConfiguration.validation.maxExecutionDuration)
        }
        runningCampaign.hardTimeoutSec = hardTimeout.epochSecond
        runningCampaign.softTimeoutSec = softTimeout?.takeIf { it < hardTimeout }?.epochSecond ?: -1
        campaignHooks.forEach {
            it.preStart(runningCampaign)
        }
        campaignService.start(tenant, runningCampaign.key, start, softTimeout, hardTimeout)

        selectedScenarios.forEach {
            campaignService.startScenario(tenant, runningCampaign.key, it, start)
            campaignReportStateKeeper.start(runningCampaign.key, it)
        }
        log.debug { "Initializing the state for the campaign ${runningCampaign.key}" }
        val campaignStartState = createInitialState(runningCampaign, factories, scenarios)
        log.info { "Starting the campaign ${configuration.name} with key ${runningCampaign.key} with scenarios ${scenarios.map { it.name }} on factories ${factories.map { it.nodeId }}" }
        campaignStartState.inject(campaignExecutionContext)
        lockProvider.withLock(campaignKey = runningCampaign.key) {
            log.trace { "Initializing the campaign state for start $campaignStartState" }
            val directives = campaignStartState.init()
            set(campaignStartState)
            directives.forEach {
                (it as? CampaignManagementDirective)?.tenant = tenant
                headChannel.publishDirective(it)
            }
        }
    }

    @LogInput
    override suspend fun abort(tenant: String, aborter: String, campaignKey: String, hard: Boolean) {
        val campaignStatus = campaignService.retrieve(tenant, campaignKey).status
        require(campaignStatus !in ENDED_STATUSES) { "The campaign $campaignKey already ended with the status $campaignStatus" }
        if (campaignStatus == ExecutionStatus.SCHEDULED) {
            tryAndLog(log) {
                lockProvider.withLock(campaignKey) {
                    campaignService.abort(tenant, aborter, campaignKey)
                }
                // The campaign was never executed, hence the hooks have to release the resources they booked when
                // it was scheduled.
                campaignHooks.forEach { hook -> tryAndLogOrNull(log) { hook.afterStop(campaignKey) } }
            }
        } else {
            tryAndLog(log) {
                lockProvider.withLock(campaignKey) {
                    abortAlreadyStartedCampaign(tenant, campaignKey, hard, aborter)
                }
            }
        }
    }

    /**
     * Cancels a campaign that is already started. The campaign might potentially be finished, the
     * abortion is a best effort.
     */
    @KTestable
    private suspend fun abortAlreadyStartedCampaign(
        tenant: String,
        campaignKey: String,
        hard: Boolean,
        aborter: String
    ) {
        val sourceCampaignState =
            requireNotNull(get(tenant, campaignKey)) { "The campaign $campaignKey is not running" }
        abortFromState(tenant, aborter, campaignKey, hard, sourceCampaignState)
    }

    override suspend fun replay(tenant: String, configurer: String, campaignKey: String): RunningCampaign {
        val campaign = campaignService.retrieveConfiguration(tenant, campaignKey)
        return start(tenant, configurer, campaign)
    }

    @LogInputAndOutput(level = Level.DEBUG)
    abstract suspend fun createInitialState(
        campaign: RunningCampaign,
        factories: Collection<Factory>,
        scenarios: List<ScenarioSummary>,
    ): CampaignExecutionState<C>

    @LogInputAndOutput
    abstract suspend fun get(tenant: String, campaignKey: CampaignKey): CampaignExecutionState<C>?

    @LogInput
    abstract suspend fun set(state: CampaignExecutionState<C>)

    /**
     * Custom abort function to abort a campaign softly or hardly when a
     * [CampaignTimeoutFeedback] is published.
     *
     * @param tenant reference of the tenant owing the campaign
     * @param campaignKey reference of the running campaign
     * @param hard specifies if the abort is a soft or hard one
     */
    private suspend fun timeoutAbort(
        tenant: String,
        campaignKey: String,
        hard: Boolean,
        sourceCampaignState: CampaignExecutionState<C>
    ) {
        tryAndLog(log) {
            abortFromState(tenant, null, campaignKey, hard, sourceCampaignState)
        }
    }

    /**
     * Aborts the campaign from its current state, unless the campaign is completed or already shutting down after its
     * last minion: it then ends with its own result.
     */
    @KTestable
    private suspend fun abortFromState(
        tenant: String,
        aborter: String?,
        campaignKey: String,
        hard: Boolean,
        sourceCampaignState: CampaignExecutionState<C>
    ) {
        if (sourceCampaignState.isCompleted) {
            return
        } else if (sourceCampaignState is CompletionState) {
            // All the minions are complete and the factories are shutting down the campaign, it ends with its own result.
            log.debug { "The campaign $campaignKey is shutting down and can no longer be aborted" }
            return
        }
        val campaignState = sourceCampaignState.abort(AbortRunningCampaign(hard))
        log.trace { "Campaign state $campaignState" }
        campaignState.inject(campaignExecutionContext)
        campaignService.abort(tenant, aborter, campaignKey)
        if (hard) {
            campaignReportStateKeeper.abort(campaignKey)
        }
        // When the new state is already completed, no factory remains to acknowledge the abortion,
        // hence the campaign is closed right away, otherwise it would never end.
        if (campaignState.isCompleted) {
            campaignService.close(tenant, campaignKey, ExecutionStatus.ABORTED, ABORTION_MESSAGE)
        }
        val directives = campaignState.init()
        set(campaignState)
        directives.forEach {
            (it as? CampaignManagementDirective)?.tenant = tenant
            headChannel.publishDirective(it)
        }
    }

    companion object {

        private const val ABORTION_MESSAGE = "The campaign was aborted"

        /**
         * Statuses of the campaigns that cannot be aborted anymore.
         */
        private val ENDED_STATUSES =
            setOf(ExecutionStatus.SUCCESSFUL, ExecutionStatus.WARNING, ExecutionStatus.FAILED, ExecutionStatus.ABORTED)

        private val log = logger()

    }
}