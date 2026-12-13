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

import io.qalipsis.api.lang.tryAndLogOrNull
import io.qalipsis.api.logging.LoggerHelper.logger
import io.qalipsis.api.report.CampaignReport
import io.qalipsis.api.report.ExecutionStatus
import io.qalipsis.core.campaigns.RunningCampaign
import io.qalipsis.core.directives.CompleteCampaignDirective
import io.qalipsis.core.directives.Directive

/**
 * Final state of a campaign, releasing its resources and publishing its report.
 *
 * @property isSuccessful whether the campaign went to its completion. Such a campaign is not closed yet, because its
 * final status depends on its report, whereas the failed and aborted ones were closed by the previous states.
 */
open class DisabledState(
    campaign: RunningCampaign,
    private val isSuccessful: Boolean = true
) : AbstractCampaignExecutionState<CampaignExecutionContext>(campaign) {

    override val isCompleted: Boolean = true

    override suspend fun doInit(): List<Directive> {
        try {
            releaseResources()
        } finally {
            // Whatever happens when releasing the resources, the campaign has to be ended.
            val report = publishReport()
            if (isSuccessful) {
                closeCampaign(report)
            }
        }
        context.campaignHooks.forEach { hook ->
            log.trace { "Calling hook on $hook $campaignKey" }
            hook.afterStop(campaignKey)
        }

        val directive = CompleteCampaignDirective(
            campaignKey = campaignKey,
            isSuccessful = isSuccessful,
            message = campaign.message,
            channel = campaign.broadcastChannel
        )
        context.campaignAutoStarter?.completeCampaign(directive)
        return listOf(directive)
    }

    private suspend fun releaseResources() {
        log.trace { "Enriching the campaign $campaignKey" }
        context.campaignService.enrich(campaign)
        log.trace { "Releasing the factories for the campaign $campaignKey" }
        context.factoryService.releaseFactories(campaign, campaign.factories.keys)
        log.trace { "Unsubscribe from feedback channel for the campaign $campaignKey" }
        context.headChannel.unsubscribeFeedback(campaign.feedbackChannel)
    }

    private suspend fun publishReport(): CampaignReport? {
        log.trace { "Aggregating the in-memory report for the campaign $campaignKey" }
        val report = tryAndLogOrNull(log) { context.campaignReportStateKeeper.generateReport(campaignKey) }
        report?.let {
            log.trace { "Publishable report for the campaign $campaignKey: $report" }
            context.reportPublishers.sortedBy { it.order }.forEach { publisher ->
                log.debug { "Publishing the report of the campaign $campaignKey by $publisher" }
                tryAndLogOrNull(log) {
                    publisher.publish(campaign.tenant, campaign.key, report)
                }
            }
        }
        return report
    }

    /**
     * Closes the campaign with the status of its report. This has no effect on a campaign already closed when its
     * report was saved.
     *
     * Without report, nothing proves the success of the campaign, which is then failed, unless it was aborted.
     */
    private suspend fun closeCampaign(report: CampaignReport?) {
        if (report != null) {
            context.campaignService.close(campaign.tenant, campaignKey, report.status)
        } else if (context.campaignService.retrieve(campaign.tenant, campaignKey).status == ExecutionStatus.ABORTED) {
            context.campaignService.close(campaign.tenant, campaignKey, ExecutionStatus.ABORTED)
        } else {
            context.campaignService.close(
                campaign.tenant,
                campaignKey,
                ExecutionStatus.FAILED,
                MISSING_REPORT_FAILURE_REASON
            )
        }
    }

    override fun toString(): String {
        return "DisabledState(campaign=$campaign, isSuccessful=$isSuccessful, isCompleted=$isCompleted)"
    }

    private companion object {

        const val MISSING_REPORT_FAILURE_REASON = "The report of the campaign could not be generated"

        val log = logger()
    }
}