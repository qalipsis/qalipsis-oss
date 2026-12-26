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

package io.qalipsis.core.head.report

import io.qalipsis.api.context.CampaignKey
import io.qalipsis.api.logging.LoggerHelper.logger
import io.qalipsis.api.report.TimeSeriesDataProvider
import io.qalipsis.api.report.TimeSeriesMeter
import jakarta.annotation.Nullable
import jakarta.inject.Singleton
import kotlinx.coroutines.CancellationException

/**
 * Helper that fetches all campaign meters from an available [TimeSeriesDataProvider] and distributes
 * them by scenario and step so that each level of the execution report receives only the relevant subset.
 *
 * When no [TimeSeriesDataProvider] is present in the context (e.g., transient standalone mode without
 * H2 or PostgreSQL) or when it fails, the result contains only empty lists.
 *
 * @author Eric Jessé
 */
@Singleton
class CampaignMeterEnricher(@Nullable private val timeSeriesDataProvider: TimeSeriesDataProvider?) {

    /**
     * Loads all meters for the given campaigns and partitions them by campaign, then by scenario and step.
     *
     * The meters are not restricted to the scenarios of the campaigns, so that the meters without scenario
     * are kept for the campaign level. A meter without scenario (or with a blank one) is a campaign meter,
     * a meter of a scenario without step (or with a blank one) is a scenario meter.
     *
     * @param tenant the reference of the tenant owning the data.
     * @param campaignKeys the unique keys of the campaigns; must not be empty.
     * @return a map from campaign key to [MeterDistribution] ready to be applied to each campaign's report.
     */
    suspend fun distribute(
        tenant: String,
        campaignKeys: Collection<CampaignKey>
    ): Map<CampaignKey, MeterDistribution> {
        if (campaignKeys.isEmpty()) return emptyMap()
        val all = retrieveMeters(tenant, campaignKeys)
            ?: return campaignKeys.associateWith { MeterDistribution(emptyList(), emptyMap(), emptyMap()) }

        val byCampaign = all.groupBy { it.campaign }

        return campaignKeys.associateWith { campaignKey ->
            val campaignMeters = mutableListOf<TimeSeriesMeter>()
            val byScenario = mutableMapOf<String, MutableList<TimeSeriesMeter>>()
            val byScenarioAndStep = mutableMapOf<String, MutableMap<String, MutableList<TimeSeriesMeter>>>()
            byCampaign[campaignKey]?.forEach { meter ->
                val scenario = meter.scenario?.takeIf(String::isNotBlank)
                val step = meter.tags?.get(TAG_STEP)?.takeIf(String::isNotBlank)
                when {
                    scenario == null -> campaignMeters += meter
                    step == null -> byScenario.getOrPut(scenario) { mutableListOf() } += meter
                    else -> byScenarioAndStep
                        .getOrPut(scenario) { mutableMapOf() }
                        .getOrPut(step) { mutableListOf() } += meter
                }
            }
            MeterDistribution(campaignMeters, byScenario, byScenarioAndStep)
        }
    }

    /**
     * Retrieves the meters from the [TimeSeriesDataProvider], if any. A failure of the storage behind the provider
     * must not prevent the campaign details from being returned, so it is logged and the meters are left out.
     */
    private suspend fun retrieveMeters(
        tenant: String,
        campaignKeys: Collection<CampaignKey>
    ): List<TimeSeriesMeter>? = try {
        timeSeriesDataProvider?.retrieveCampaignMeters(tenant, campaignKeys)
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        log.error(e) { "The meters of the campaigns $campaignKeys could not be retrieved, they are omitted: ${e.message}" }
        null
    }

    private companion object {
        const val TAG_STEP = "step"

        val log = logger()
    }
}

/**
 * Result of partitioning campaign meters across the three levels of the execution report.
 */
data class MeterDistribution(
    val campaignMeters: List<TimeSeriesMeter>,
    val byScenario: Map<String, List<TimeSeriesMeter>>,
    val byScenarioAndStep: Map<String, Map<String, List<TimeSeriesMeter>>>
) {

    fun scenarioMeters(scenarioName: String): List<TimeSeriesMeter> = byScenario[scenarioName].orEmpty()

    fun stepMeters(scenarioName: String, stepName: String): List<TimeSeriesMeter> =
        byScenarioAndStep[scenarioName]?.get(stepName).orEmpty()
}
