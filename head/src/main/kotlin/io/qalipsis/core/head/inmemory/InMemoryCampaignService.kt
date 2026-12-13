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

import io.micronaut.context.annotation.Requirements
import io.micronaut.context.annotation.Requires
import io.qalipsis.api.context.CampaignKey
import io.qalipsis.api.context.ScenarioName
import io.qalipsis.api.query.Page
import io.qalipsis.api.report.ExecutionStatus
import io.qalipsis.api.report.ExecutionStatus.IN_PROGRESS
import io.qalipsis.api.report.ExecutionStatus.QUEUED
import io.qalipsis.core.campaigns.RunningCampaign
import io.qalipsis.core.configuration.ExecutionEnvironments
import io.qalipsis.core.head.campaign.CampaignService
import io.qalipsis.core.head.hook.CampaignHook
import io.qalipsis.core.head.model.Campaign
import io.qalipsis.core.head.model.CampaignConfiguration
import io.qalipsis.core.head.model.Scenario
import io.qalipsis.core.head.model.converter.CampaignConfigurationConverter
import io.qalipsis.core.head.orchestration.CampaignReportStateKeeper
import jakarta.inject.Singleton
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.time.Instant

@Singleton
@Requirements(
    Requires(env = [ExecutionEnvironments.HEAD, ExecutionEnvironments.STANDALONE]),
    Requires(env = [ExecutionEnvironments.TRANSIENT])
)
class InMemoryCampaignService(
    private val campaignConfigurationConverter: CampaignConfigurationConverter,
    private val hooks: List<CampaignHook>,
    private val campaignReportStateKeeper: CampaignReportStateKeeper
) : CampaignService {

    private var currentCampaign: Campaign? = null

    private var currentCampaignConfiguration: CampaignConfiguration? = null

    private val updateLock = Mutex(false)

    override suspend fun create(
        tenant: String,
        configurer: String,
        campaignConfiguration: CampaignConfiguration
    ): RunningCampaign {
        val runningCampaign = campaignConfigurationConverter.convertConfiguration(tenant, campaignConfiguration)

        hooks.forEach { hook -> hook.preCreate(campaignConfiguration, runningCampaign) }

        updateLock.withLock {
            currentCampaignConfiguration = campaignConfiguration
            currentCampaign = Campaign(
                version = Instant.now(),
                key = runningCampaign.key,
                creation = Instant.now(),
                name = campaignConfiguration.name,
                speedFactor = campaignConfiguration.speedFactor,
                scheduledMinions = campaignConfiguration.scenarios.values.sumOf { it.minionsCount },
                hardTimeout = if (campaignConfiguration.hardTimeout == true) (Instant.now() + campaignConfiguration.timeout) else Instant.MIN,
                softTimeout = if (campaignConfiguration.hardTimeout == false) (Instant.now() + campaignConfiguration.timeout) else Instant.MIN,
                start = null,
                end = null,
                status = QUEUED,
                configurerName = null,
                aborterName = null,
                configuredScenarios = campaignConfiguration.scenarios.map {
                    Scenario(
                        Instant.now(),
                        it.key,
                        it.value.minionsCount
                    )
                },
                zones = campaignConfiguration.scenarios.values.flatMap { it.zones?.keys.orEmpty() }.toSet()
            )
            currentCampaign!!
        }

        return runningCampaign
    }

    override suspend fun retrieve(tenant: String, campaignKey: CampaignKey): Campaign {
        return currentCampaign!!
    }

    override suspend fun retrieveConfiguration(tenant: String, campaignKey: CampaignKey): CampaignConfiguration {
        return currentCampaignConfiguration!!
    }

    override suspend fun prepare(tenant: String, campaignKey: CampaignKey) {
        updateLock.withLock {
            currentCampaign = currentCampaign?.copy(status = IN_PROGRESS)
        }
    }

    override suspend fun start(
        tenant: String,
        campaignKey: CampaignKey,
        start: Instant,
        softTimeout: Instant?,
        hardTimeout: Instant?
    ) {
        updateLock.withLock {
            currentCampaign =
                currentCampaign?.copy(start = Instant.now(), softTimeout = softTimeout, hardTimeout = hardTimeout)
        }
    }

    override suspend fun startScenario(
        tenant: String,
        campaignKey: CampaignKey,
        scenarioName: ScenarioName,
        start: Instant
    ) = Unit

    override suspend fun closeScenario(tenant: String, campaignKey: CampaignKey, scenarioName: ScenarioName) = Unit

    override suspend fun close(
        tenant: String,
        campaignKey: CampaignKey,
        result: ExecutionStatus,
        failureReason: String?
    ): Campaign {
        val campaign = updateLock.withLock {
            if (currentCampaign?.end == null) {
                val currentFailureReason = currentCampaign?.failureReason
                currentCampaign = currentCampaign!!.copy(
                    end = Instant.now(),
                    status = result,
                    failureReason = currentFailureReason ?: failureReason
                )
            }
            currentCampaign!!
        }
        // Like the persistent service, the status of the first close is kept, and the report has to reflect it
        // (e.g. ABORTED after a hard abort, rather than the FAILED of the subsequent failure state).
        campaignReportStateKeeper.complete(
            campaignKey,
            campaign.status,
            // The message of a campaign that did not fail should not be reported as an error.
            (campaign.failureReason ?: failureReason).takeIf { campaign.status in CampaignService.FORCED_STATUSES }
        )
        return campaign
    }

    override suspend fun search(
        tenant: String, filters: Collection<String>, sort: String?, page: Int, size: Int, excludedStatuses: Collection<ExecutionStatus>
    ): Page<Campaign> {
        // Nothing to do.
        return Page(0, 0, 0, emptyList())
    }

    override suspend fun abort(tenant: String, aborter: String?, campaignKey: String) {
        currentCampaign = currentCampaign!!.copy(status = ExecutionStatus.ABORTED)
    }

    override suspend fun enrich(runningCampaign: RunningCampaign) {
        currentCampaign = currentCampaign!!.let { campaign ->
            campaign.copy(failureReason = runningCampaign.message.takeIf(String::isNotBlank) ?: campaign.failureReason)
        }
    }
}