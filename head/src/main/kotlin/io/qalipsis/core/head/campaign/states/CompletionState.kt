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

import io.qalipsis.api.lang.concurrentSet
import io.qalipsis.api.report.ExecutionStatus
import io.qalipsis.core.campaigns.RunningCampaign
import io.qalipsis.core.directives.CampaignShutdownDirective
import io.qalipsis.core.directives.Directive
import io.qalipsis.core.feedbacks.CampaignShutdownFeedback
import io.qalipsis.core.feedbacks.Feedback

open class CompletionState(
    campaign: RunningCampaign
) : AbstractCampaignExecutionState<CampaignExecutionContext>(campaign) {

    private val expectedFeedbacks = concurrentSet(campaign.factories.keys)

    override suspend fun doInit(): List<Directive> {
        return if (campaign.factories.isEmpty()) {
            // There is no factory left to acknowledge the shutdown, hence the campaign is terminated right away.
            initialize(complete())
        } else {
            listOf(
                CampaignShutdownDirective(
                    campaignKey = campaignKey,
                    channel = campaign.broadcastChannel
                )
            )
        }
    }

    /**
     * Completes the report of the campaign. The campaign itself is only closed by the [DisabledState], with the status
     * resolved from the report: the completion of all the scenarios does not mean that they are successful.
     */
    protected suspend fun complete(): CampaignExecutionState<CampaignExecutionContext> {
        context.campaignReportStateKeeper.complete(campaignKey, ExecutionStatus.SUCCESSFUL)
        return successfulDisabledState(campaign)
    }

    /**
     * Creates the state to apply when the campaign successfully completed. Implementations keeping their own
     * persistent context should return a state cleaning it.
     */
    protected open fun successfulDisabledState(campaign: RunningCampaign): CampaignExecutionState<CampaignExecutionContext> =
        DisabledState(campaign)

    override suspend fun doTransition(feedback: Feedback): CampaignExecutionState<CampaignExecutionContext> {
        return if (feedback is CampaignShutdownFeedback && feedback.status.isDone) {
            expectedFeedbacks -= feedback.nodeId
            if (expectedFeedbacks.isEmpty()) {
                complete()
            } else {
                this
            }
        } else {
            this
        }
    }

    override fun toString(): String {
        return "CompletionState(campaign=$campaign, expectedFeedbacks=$expectedFeedbacks)"
    }

}