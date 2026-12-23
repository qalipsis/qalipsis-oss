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

package io.qalipsis.core.factory.init

import io.qalipsis.api.context.ScenarioName
import io.qalipsis.api.runtime.Scenario
import io.qalipsis.core.campaigns.ScenarioConfiguration
import io.qalipsis.core.campaigns.ScenarioSummary

/**
 * Interface of a service in charge of reading the scenario specifications and converting them into executable
 * scenarios.
 *
 * @author Eric Jessé
 */
interface ScenariosInitializer {

    /**
     * Reloads and converts all the enabled scenarios, replacing and removing the ones previously loaded, then
     * declares them to the head. On failure, the scenarios previously loaded are kept.
     *
     * The call blocks the current thread until the scenarios are declared, and must not happen while a campaign
     * is running.
     */
    fun refresh()

    /**
     * Loads and converts all the enabled scenarios without starting them nor declaring them to the head,
     * to verify that they are valid.
     *
     * @return the converted scenarios
     * @throws Exception the first error found in the scenarios
     */
    fun validate(): Collection<Scenario>

    /**
     * Builds the scenarios of a single campaign, until [restoreScenarios] is called: the scenarios declared in a
     * document of the campaign, and the ones of the factory with a configuration of the campaign. The other ones are
     * kept as is. The scenarios previously built for a campaign are restored first.
     *
     * The call blocks the current thread until the scenarios are converted.
     *
     * @param scenarios configuration of the scenarios of the campaign
     * @throws IllegalArgumentException when a scenario cannot be built for the campaign, the scenarios of the factory
     * are then restored
     */
    fun configureScenarios(scenarios: Map<ScenarioName, ScenarioConfiguration>)

    /**
     * Puts back the scenarios replaced by [configureScenarios].
     */
    fun restoreScenarios()


    /**
     * Builds the scenarios declared in [descriptor] to describe them, without making them available in the factory.
     *
     * @param configuration values of the configuration of a campaign, by scenario: when set, only its scenarios are
     * built, with their values
     * @throws IllegalArgumentException when the document is not valid, or when the factory does not support the
     * declarative scenarios
     */
    fun dryRun(descriptor: String, configuration: Map<ScenarioName, Map<String, String>>? = null): Collection<ScenarioSummary>
}
