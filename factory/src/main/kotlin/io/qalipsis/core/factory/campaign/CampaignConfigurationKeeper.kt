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
package io.qalipsis.core.factory.campaign

import io.micronaut.core.order.Ordered
import io.qalipsis.api.context.ScenarioName
import jakarta.inject.Singleton

/**
 * Keeps the values of the configuration properties that the running campaign sets for each of its scenarios, so that
 * the scenarios built when the factory starts read them while their steps are executed.
 */
@Singleton
class CampaignConfigurationKeeper : CampaignLifeCycleAware {

    @Volatile
    private var configurations = emptyMap<ScenarioName, Map<String, String>>()

    // Before the other components: the steps may read the configuration as soon as the campaign starts.
    override fun getOrder() = Ordered.HIGHEST_PRECEDENCE

    override suspend fun init(campaign: Campaign) {
        configurations = campaign.scenarios.mapValues { (_, scenario) -> scenario.configuration }
    }

    override suspend fun close(campaign: Campaign) {
        configurations = emptyMap()
    }

    /**
     * Returns the value of the property [key] that the running campaign sets for [scenarioName], or `null` when it
     * does not set it.
     */
    operator fun get(scenarioName: ScenarioName, key: String): String? = configurations[scenarioName]?.get(key)
}
