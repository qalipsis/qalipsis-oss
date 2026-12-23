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

package io.qalipsis.core.head.inmemory

import io.aerisconsulting.catadioptre.KTestable
import io.micronaut.context.annotation.Requirements
import io.micronaut.context.annotation.Requires
import io.micronaut.context.annotation.Secondary
import io.qalipsis.api.Executors
import io.qalipsis.api.context.CampaignKey
import io.qalipsis.core.campaigns.RunningCampaign
import io.qalipsis.core.campaigns.ScenarioSummary
import io.qalipsis.core.configuration.ExecutionEnvironments
import io.qalipsis.core.head.campaign.AbstractCampaignExecutor
import io.qalipsis.core.head.campaign.CampaignScenarioVerifier
import io.qalipsis.core.head.campaign.CampaignConstraintsProvider
import io.qalipsis.core.head.campaign.CampaignService
import io.qalipsis.core.head.campaign.ChannelNameFactory
import io.qalipsis.core.head.campaign.states.CampaignExecutionContext
import io.qalipsis.core.head.campaign.states.CampaignExecutionState
import io.qalipsis.core.head.campaign.states.EmptyState
import io.qalipsis.core.head.campaign.states.FactoryAssignmentState
import io.qalipsis.core.head.communication.HeadChannel
import io.qalipsis.core.head.factory.FactoryService
import io.qalipsis.core.head.hook.CampaignHook
import io.qalipsis.core.head.lock.LockProvider
import io.qalipsis.core.head.model.CampaignConfiguration
import io.qalipsis.core.head.model.Factory
import io.qalipsis.core.head.orchestration.CampaignReportStateKeeper
import jakarta.inject.Named
import jakarta.inject.Singleton
import kotlinx.coroutines.CoroutineScope

/**
 * Component to manage a new Campaign for all the known scenarios.
 *
 * @author Eric Jessé
 */
@Singleton
@Secondary
@Requirements(
    Requires(env = [ExecutionEnvironments.STANDALONE, ExecutionEnvironments.SINGLE_HEAD])
)
class StandaloneCampaignExecutor(
    headChannel: HeadChannel,
    factoryService: FactoryService,
    campaignService: CampaignService,
    campaignReportStateKeeper: CampaignReportStateKeeper,
    campaignConstraintsProvider: CampaignConstraintsProvider,
    @Named(Executors.ORCHESTRATION_EXECUTOR_NAME) coroutineScope: CoroutineScope,
    campaignExecutionContext: CampaignExecutionContext,
    campaignHooks: Collection<CampaignHook>,
    lockProvider: LockProvider,
    channelNameFactory: ChannelNameFactory,
    scenarioVerifiers: Collection<CampaignScenarioVerifier> = emptyList()
) : AbstractCampaignExecutor<CampaignExecutionContext>(
    headChannel,
    factoryService,
    campaignService,
    campaignReportStateKeeper,
    coroutineScope,
    campaignExecutionContext,
    campaignConstraintsProvider,
    campaignHooks,
    lockProvider,
    channelNameFactory,
    scenarioVerifiers
) {

    @KTestable
    private var currentCampaignState: CampaignExecutionState<CampaignExecutionContext> = EmptyState

    override suspend fun start(
        tenant: String,
        configurer: String,
        configuration: CampaignConfiguration
    ): RunningCampaign {
        require(currentCampaignState.isCompleted) { "A campaign is already running, please wait for its completion or cancel it" }
        return super.start(tenant, configurer, configuration)
    }

    override suspend fun createInitialState(
        campaign: RunningCampaign,
        factories: Collection<Factory>,
        scenarios: List<ScenarioSummary>
    ): CampaignExecutionState<CampaignExecutionContext> {
        return FactoryAssignmentState(campaign, factories, scenarios)
    }

    override suspend fun get(
        tenant: String,
        campaignKey: CampaignKey
    ): CampaignExecutionState<CampaignExecutionContext> {
        return currentCampaignState
    }

    override suspend fun set(state: CampaignExecutionState<CampaignExecutionContext>) {
        currentCampaignState = state
    }

}
