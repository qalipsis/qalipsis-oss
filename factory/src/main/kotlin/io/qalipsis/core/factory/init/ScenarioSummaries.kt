/*
 * QALIPSIS
 * Copyright (C) 2026 AERIS IT Solutions GmbH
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

import io.qalipsis.api.runtime.Scenario
import io.qalipsis.core.campaigns.DirectedAcyclicGraphSummary
import io.qalipsis.core.campaigns.ScenarioParameterSummary
import io.qalipsis.core.campaigns.ScenarioSummary

/**
 * Describes the scenario for the head.
 */
internal fun Scenario.toSummary() = ScenarioSummary(
    name = name,
    description = description,
    version = version,
    builtAt = builtAt,
    source = source,
    minionsCount = minionsCount,
    directedAcyclicGraphs = dags.map {
        DirectedAcyclicGraphSummary(
            name = it.name,
            isSingleton = it.isSingleton,
            isRoot = it.isRoot,
            isUnderLoad = it.isUnderLoad,
            numberOfSteps = it.stepsCount,
            tags = it.tags
        )
    },
    parameters = parameters.map {
        ScenarioParameterSummary(
            key = it.key,
            type = it.type,
            required = it.required,
            defaultValue = it.defaultValue.orEmpty(),
            description = it.description.orEmpty(),
            secret = it.secret
        )
    },
    stepTypes = stepTypes
)
