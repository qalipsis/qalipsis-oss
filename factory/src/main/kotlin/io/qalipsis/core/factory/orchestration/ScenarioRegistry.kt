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

package io.qalipsis.core.factory.orchestration

import io.qalipsis.api.context.DirectedAcyclicGraphName
import io.qalipsis.api.context.ScenarioName
import io.qalipsis.api.runtime.DirectedAcyclicGraph
import io.qalipsis.api.runtime.Scenario

/**
 * Global registry of all the scenarios available in the context.
 *
 * @author Eric Jessé
 */
interface ScenarioRegistry {

    operator fun contains(scenarioName: ScenarioName): Boolean

    operator fun get(scenarioName: ScenarioName): Scenario?

    operator fun get(scenarioName: ScenarioName, dagId: DirectedAcyclicGraphName): DirectedAcyclicGraph?

    fun add(scenario: Scenario)

    /**
     * Removes the scenario named [scenarioName] and its DAGs, returning the removed scenario if any.
     */
    fun remove(scenarioName: ScenarioName): Scenario?

    fun all(): Collection<Scenario>

}