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

package io.qalipsis.core.scenario.descriptor.loader

import io.qalipsis.core.campaigns.ScenarioSummary
import java.time.Instant

/**
 * Reads the scenarios declared in a YAML or JSON document without building them, hence without the plugins.
 */
object DescriptorOutlines {

    /**
     * Describes the scenarios declared in [content] as far as possible without building them: their workflow and the
     * types of their steps are empty.
     *
     * @param name name of the document in the errors
     * @throws io.qalipsis.api.scenario.descriptor.DescriptorException when the document is not valid, the exception
     * gives the location of the error
     * @throws IllegalArgumentException when a scenario is declared several times in the document
     */
    fun read(name: String, content: String): List<DescriptorOutline> =
        DescriptorScenarioLoader.createUnique(DescriptorFile(name, content, Instant.now()))
            .map { DescriptorOutline(it.outline(), it.isBuildableWithoutCampaign) }
}

/**
 * Scenario declared in a document, before it is built.
 *
 * @property summary description of the scenario, without its workflow
 * @property isBuildableWithoutCampaign whether the scenario can be built without the configuration of a campaign: a
 * property without default or a secret has no value before
 */
data class DescriptorOutline(val summary: ScenarioSummary, val isBuildableWithoutCampaign: Boolean)
