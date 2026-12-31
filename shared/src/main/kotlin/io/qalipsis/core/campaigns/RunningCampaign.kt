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

package io.qalipsis.core.campaigns

import io.qalipsis.api.context.CampaignKey
import io.qalipsis.api.context.DirectedAcyclicGraphName
import io.qalipsis.api.context.NodeId
import io.qalipsis.api.context.ScenarioName
import io.qalipsis.core.executionprofile.ExecutionProfileConfiguration
import kotlinx.serialization.Serializable
import java.util.concurrent.ConcurrentHashMap
import jakarta.validation.constraints.Min
import jakarta.validation.constraints.NotEmpty

/**
 * Configuration of a running campaign in QALIPSIS.
 *
 * All the fields are non-nullable for serialization purpose.
 *
 * @property tenant reference of the tenant owning the campaign
 * @property key unique identifier of the campaign
 * @property speedFactor acceleration factor of the ramp-up
 * @property startOffsetMs time to wait until the campaign warm-up and the start of the first minions
 * @property hardTimeoutSec seconds after which a running campaign is aborted hardly and generating a failure
 * @property softTimeoutSec seconds after which a running campaign is aborted softly while keeping the execution state
 * @property scenarios configuration of each scenario
 * @property factories configuration of each factory implied in the campaign
 * @property broadcastChannel channel to use to send a message to all the factories involved in the campaign
 * @property feedbackChannel channel to use to send a feedback to the head
 * @property message optional informational or error message, if not empty
 */
@Serializable
data class RunningCampaign(
    val tenant: String = "",
    val key: CampaignKey,
    val speedFactor: Double = 1.0,
    val startOffsetMs: Long = 1000,
    val scenarios: Map<ScenarioName, ScenarioConfiguration> = emptyMap()
) {

    var hardTimeoutSec: Long = -1

    var softTimeoutSec: Long = -1

    val factories: MutableMap<NodeId, FactoryConfiguration> = ConcurrentHashMap()

    lateinit var broadcastChannel: String

    lateinit var feedbackChannel: String

    var message: String = ""

    operator fun contains(factory: NodeId) = !factories[factory]?.assignment.isNullOrEmpty()

    /**
     * Removes the factory from the ones assigned to the factory.
     */
    fun unassignFactory(factory: NodeId) {
        factories.remove(factory)
    }

    /**
     * Removes the assigned scenario from the factory.
     * If the factory has no longer assignment, it is also unassigned.
     */
    fun unassignScenarioOfFactory(scenario: ScenarioName, factory: NodeId) {
        factories[factory]?.let { it ->
            it.assignment.remove(scenario)
            if (it.assignment.isEmpty()) {
                factories.remove(factory)
            }
        }
    }

    override fun toString(): String {
        return "RunningCampaign(tenant='$tenant', key='$key', speedFactor=$speedFactor, startOffsetMs=$startOffsetMs, hardTimeout=$hardTimeoutSec, softTimeout=$softTimeoutSec, scenarios=$scenarios, factories=$factories, message='$message')"
    }

}

/**
 * Configuration of a scenario in a running campaign.
 *
 * @property configuration values of the configuration properties of the scenario for this campaign only, taking
 * precedence over the other sources of configuration
 * @property descriptor YAML or JSON document declaring the scenario, when the factories have to build it for this
 * campaign only instead of using the one they have, empty otherwise (not nullable for the serialization in ProtoBuf)
 */
@Serializable
data class ScenarioConfiguration(
    val minionsCount: Int,
    val executionProfileConfiguration: ExecutionProfileConfiguration,
    val zones: Map<String, Int> = emptyMap(),
    val configuration: Map<String, String> = emptyMap(),
    val descriptor: String = ""
) {

    override fun toString() =
        "ScenarioConfiguration(minionsCount=$minionsCount, executionProfileConfiguration=$executionProfileConfiguration, " +
                "zones=$zones, configuration=$configuration, descriptor=${descriptor.length} characters)"
}

@Serializable
data class FactoryConfiguration(
    val unicastChannel: String,
    val assignment: MutableMap<ScenarioName, FactoryScenarioAssignment> = ConcurrentHashMap()
)

/**
 * Assignment of DAGs of a scenario to a given factory.
 *
 * @property scenarioName name of the scenario
 * @property dags names of the directed acyclic graphs assigned to the factory
 * @property maximalMinionsCount maximal count of minions the factory can run for this scenario
 */
@Serializable
data class FactoryScenarioAssignment(
    val scenarioName: ScenarioName,
    @field:NotEmpty
    val dags: Collection<DirectedAcyclicGraphName>,
    @field:Min(1)
    val maximalMinionsCount: Int = Int.MAX_VALUE
)