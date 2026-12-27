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

package io.qalipsis.core.head.campaign.states

import io.qalipsis.api.report.CampaignReportPublisher
import io.qalipsis.core.head.campaign.CampaignAutoStarter
import io.qalipsis.core.head.campaign.CampaignSecretsSealer
import io.qalipsis.core.head.campaign.CampaignService
import io.qalipsis.core.head.communication.HeadChannel
import io.qalipsis.core.head.factory.FactoryService
import io.qalipsis.core.head.hook.CampaignHook
import io.qalipsis.core.head.orchestration.CampaignReportStateKeeper
import io.qalipsis.core.head.orchestration.FactoryWorkflowAssignmentResolver
import jakarta.annotation.Nullable
import jakarta.inject.Singleton

/**
 * Context containing the required components for the execution of a campaign state.
 *
 * @author Eric Jessé
 */
@Singleton
class CampaignExecutionContext(
    val campaignService: CampaignService,
    val factoryService: FactoryService,
    val campaignReportStateKeeper: CampaignReportStateKeeper,
    val headChannel: HeadChannel,
    val assignmentResolver: FactoryWorkflowAssignmentResolver,
    val reportPublishers: Collection<CampaignReportPublisher>,
    @Nullable val campaignAutoStarter: CampaignAutoStarter?,
    val campaignHooks: Collection<CampaignHook>,
    val delayedFeedbackManager: DelayedFeedbackManager,
    @Nullable val campaignSecretsSealer: CampaignSecretsSealer? = null,
)