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

package io.qalipsis.core.scenario

import io.qalipsis.api.context.ScenarioName
import io.qalipsis.api.scenario.ConfiguredScenarioSpecification

/**
 * Builds the specifications of the scenarios of a single campaign: either a scenario of the factory built again with
 * the configuration of the campaign, or a scenario declared in a document received with the campaign.
 *
 * Only the scenarios whose configuration is resolved when their specification is built, such as the declarative
 * scenarios, can be built again.
 */
interface CampaignSpecificationBuilder {

    /**
     * Types of the steps that can be built in a declarative scenario, as written in the documents.
     */
    val stepTypes: Set<String>

    /**
     * Builds again [specification] with [configuration] taking precedence over the other sources of configuration.
     *
     * @return the new specification, or `null` when [specification] was not built by this builder
     * @throws IllegalArgumentException when [configuration] is not valid for the scenario
     */
    fun build(
        specification: ConfiguredScenarioSpecification,
        configuration: Map<String, String>
    ): ConfiguredScenarioSpecification?

    /**
     * Builds the scenario [scenarioName] declared in [descriptor], with [configuration] taking precedence over the
     * other sources of configuration.
     *
     * @param descriptor YAML or JSON document declaring the scenario
     * @return the specification, or `null` when this builder does not support the documents
     * @throws IllegalArgumentException when the document or [configuration] is not valid, or when the document does
     * not declare [scenarioName]
     */
    fun build(
        scenarioName: ScenarioName,
        descriptor: String,
        configuration: Map<String, String>
    ): ConfiguredScenarioSpecification?

    /**
     * Creates the specifications of the scenarios declared in [descriptor] to verify the document without executing it:
     * all of them with their default configuration, or only the ones of [configuration] with their values.
     *
     * @return the specifications by name, or `null` when this builder does not support the documents
     * @throws IllegalArgumentException when the document is not valid, a [io.qalipsis.api.scenario.descriptor.DescriptorException]
     * giving the location of the error
     */
    fun buildAll(
        descriptor: String,
        configuration: Map<ScenarioName, Map<String, String>>? = null
    ): Map<ScenarioName, ConfiguredScenarioSpecification>?
}
