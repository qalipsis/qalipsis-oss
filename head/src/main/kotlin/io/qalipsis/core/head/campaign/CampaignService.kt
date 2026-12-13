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

import io.qalipsis.api.context.CampaignKey
import io.qalipsis.api.context.ScenarioName
import io.qalipsis.api.query.Page
import io.qalipsis.api.report.ExecutionStatus
import io.qalipsis.core.campaigns.RunningCampaign
import io.qalipsis.core.head.model.Campaign
import io.qalipsis.core.head.model.CampaignConfiguration
import java.time.Instant

/**
 * Service in charge of maintaining the campaigns.
 *
 * @author Eric Jessé
 */
interface CampaignService {

    /**
     * Saves a new campaign for the first time.
     * @param configurer consider the user's name who configure the campaign
     */
    suspend fun create(
        tenant: String,
        configurer: String,
        campaignConfiguration: CampaignConfiguration
    ): RunningCampaign

    suspend fun retrieve(tenant: String, campaignKey: CampaignKey): Campaign

    suspend fun retrieveConfiguration(tenant: String, campaignKey: CampaignKey): CampaignConfiguration

    /**
     * Marks the campaign as in preparation.
     */
    suspend fun prepare(tenant: String, campaignKey: CampaignKey)

    /**
     * Marks the campaign as started.
     */
    suspend fun start(
        tenant: String,
        campaignKey: CampaignKey,
        start: Instant,
        softTimeout: Instant?,
        hardTimeout: Instant?
    )

    /**
     * Marks the scenario as started.
     */
    suspend fun startScenario(tenant: String, campaignKey: CampaignKey, scenarioName: ScenarioName, start: Instant)

    /**
     * Marks the scenario as completed.
     */
    suspend fun closeScenario(tenant: String, campaignKey: CampaignKey, scenarioName: ScenarioName)

    /**
     * Marks a campaign as completed.
     */
    suspend fun close(
        tenant: String,
        campaignKey: CampaignKey,
        result: ExecutionStatus,
        failureReason: String? = null
    ): Campaign

    /**
     * Returns list of all campaigns. Filter is a comma-separated list of values to apply
     * as wildcard filters on the campaign, user and scenario names. For example,  “foo,bar” and *foo* or *bar* will
     * be searched in both the campaign, user and the scenario names. ExcludedStatuses is a comma-separated list of
     * campaign statuses that should not be included in the search result.
     */
    suspend fun search(tenant: String, filters: Collection<String>, sort: String?, page: Int, size: Int, excludedStatuses: Collection<ExecutionStatus> = emptyList()): Page<Campaign>

    /**
     * Sets the user who aborted the campaign.
     */
    suspend fun abort(tenant: String, aborter: String?, campaignKey: CampaignKey)

    /**
     * Enrich the details of the campaign, based upon the content of [runningCampaign].
     */
    suspend fun enrich(runningCampaign: RunningCampaign)

    companion object {

        /**
         * Final statuses set when a campaign is stopped before its completion. They prevail on the status of its report.
         */
        val FORCED_STATUSES = setOf(ExecutionStatus.ABORTED, ExecutionStatus.FAILED)
    }
}
