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

import io.qalipsis.core.campaigns.ScenarioSummary
import io.qalipsis.core.head.model.CampaignConfiguration

/**
 * Verifies the scenarios of a campaign that could not be built before, such as the ones declared in a file with
 * configuration without default value, using the configuration of the campaign.
 */
interface CampaignScenarioVerifier {

    /**
     * Builds the scenarios of [scenarios] that it can verify with the [configuration] of the campaign, and returns all
     * the [scenarios], the verified ones with their workflow.
     *
     * @throws IllegalArgumentException when a scenario cannot be built, with the reasons
     */
    suspend fun verify(
        tenant: String,
        configuration: CampaignConfiguration,
        scenarios: List<ScenarioSummary>
    ): List<ScenarioSummary>
}
