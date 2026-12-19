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
import io.qalipsis.api.context.StepName
import io.qalipsis.api.exceptions.InvalidSpecificationException
import io.qalipsis.api.steps.StepNames
import io.qalipsis.api.steps.StepSpecification
import io.qalipsis.core.factory.orchestration.StepUtils.type
import java.util.Collections
import java.util.IdentityHashMap

/**
 * Validates the names of the step specifications of a scenario and names the ones the user did not name.
 *
 * The generated names only depend on the name of the scenario, the position of the step in the tree of the
 * specifications and its type: they are the same on all the factories and after a restart. The tree is walked
 * sequentially, unlike the conversion that converts the sibling steps concurrently.
 *
 * @author Eric Jessé
 */
internal object StepSpecificationNames {

    private const val PATH_SEPARATOR = "."

    /**
     * Validates the names of all the step specifications reachable from [rootSteps], then generates the missing ones.
     *
     * @throws InvalidSpecificationException when a name contains characters that are not allowed
     */
    fun resolve(scenarioName: ScenarioName, rootSteps: List<StepSpecification<*, *, *>>) {
        val stepsByPath = linkedMapOf<String, StepSpecification<*, *, *>>()
        collect(rootSteps, "", stepsByPath, Collections.newSetFromMap(IdentityHashMap()))

        stepsByPath.values.filterNot { StepNames.requiresGeneration(it.name) }.forEach { validate(scenarioName, it) }

        val usedNames = stepsByPath.values.mapTo(mutableSetOf(), StepSpecification<*, *, *>::name)
        stepsByPath.filterValues { StepNames.requiresGeneration(it.name) }.forEach { (path, step) ->
            step.name = generateUniqueName(scenarioName, path, step, usedNames)
            usedNames += step.name
        }
    }

    /**
     * Collects the steps in the order of the tree, with their path, made of their positions among their siblings.
     */
    private fun collect(
        steps: List<StepSpecification<*, *, *>>,
        parentPath: String,
        stepsByPath: MutableMap<String, StepSpecification<*, *, *>>,
        visitedSteps: MutableSet<StepSpecification<*, *, *>>
    ) {
        steps.forEachIndexed { index, step ->
            if (visitedSteps.add(step)) {
                val path = "$parentPath$PATH_SEPARATOR$index"
                stepsByPath[path] = step
                collect(step.nextSteps, path, stepsByPath, visitedSteps)
            }
        }
    }

    private fun validate(scenarioName: ScenarioName, step: StepSpecification<*, *, *>) {
        if (!StepNames.isValid(step.name)) {
            throw InvalidSpecificationException(
                "The name '${step.name}' of the step of type ${step.type} in the scenario $scenarioName is not valid, only ${StepNames.ALLOWED_CHARACTERS} are allowed"
            )
        }
    }

    /**
     * Generates a name for [step], with a salt in the rare case where the name is already used.
     */
    private fun generateUniqueName(
        scenarioName: ScenarioName,
        path: String,
        step: StepSpecification<*, *, *>,
        usedNames: Set<StepName>
    ): StepName = generateSequence(0) { it + 1 }
        .map { salt -> StepNames.generate(step.name, step.type, scenarioName, path, step.type, salt) }
        .first { it !in usedNames }
}
