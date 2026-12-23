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

import io.qalipsis.api.scenario.ScenarioSource
import io.micronaut.core.annotation.Introspected
import io.qalipsis.api.context.DirectedAcyclicGraphName
import io.qalipsis.api.context.ScenarioName
import io.qalipsis.api.serialization.InstantKotlinSerializer
import io.qalipsis.core.executionprofile.DefaultExecutionProfileConfiguration
import io.qalipsis.core.executionprofile.ExecutionProfileConfiguration
import io.qalipsis.core.persistence.InMemoryEntity
import io.swagger.v3.oas.annotations.media.Schema
import kotlinx.serialization.Serializable
import java.time.Instant


/**
 * Contains all the details of a [io.qalipsis.api.orchestration.Scenario] that are relevant for the head.
 *
 * @author Eric Jessé
 */
@Introspected
@Serializable
@Schema(
    name = "ScenarioSummary",
    title = "Scenario summary of QALIPSIS",
    description = "Details of a scenario that can be executed in QALIPSIS"
)
data class ScenarioSummary(
    @field:Schema(description = "Name of the Scenario")
    override var name: ScenarioName,
    @field:Schema(description = "Description of the Scenario, if any", required = false)
    val description: String? = null,
    @field:Schema(description = "Version of the Scenario", required = true)
    val version: String,
    @field:Schema(description = "Instant when the scenario was compiled", required = true)
    @Serializable(with = InstantKotlinSerializer::class)
    val builtAt: Instant,
    @field:Schema(description = "Default count of minions executing the scenario")
    val minionsCount: Int,
    @field:Schema(description = "List of directed acyclic graphs structuring the workflow of the scenario")
    val directedAcyclicGraphs: List<DirectedAcyclicGraphSummary>,
    @field:Schema(description = "Details of the execution profile to start the minions in the scenario")
    val executionProfileConfiguration: ExecutionProfileConfiguration = DefaultExecutionProfileConfiguration(),
    @field:Schema(description = "Origin of the definition of the scenario: CODE for the Kotlin DSL, FILE for a YAML or JSON file")
    val source: ScenarioSource = ScenarioSource.CODE,
    @field:Schema(description = "Configuration parameters declared by the scenario, which can be set when starting a campaign")
    val parameters: List<ScenarioParameterSummary> = emptyList(),
    @field:Schema(description = "Types of the steps used by a scenario declared in a YAML or JSON file")
    val stepTypes: Set<String> = emptySet(),
    @field:Schema(
        description = "Whether the scenario was built: a scenario declared in a file with configuration without default value is only built at its first campaign"
    )
    val verified: Boolean = true
) : InMemoryEntity<ScenarioName>

/**
 * Configuration parameter declared by a scenario.
 */
@Introspected
@Serializable
@Schema(
    name = "ScenarioParameterSummary",
    title = "Configuration parameter of a scenario",
    description = "Configuration parameter declared by a scenario, which can be set when starting a campaign"
)
data class ScenarioParameterSummary(
    @field:Schema(description = "Key of the parameter", example = "target.url")
    val key: String,
    @field:Schema(description = "Type of the value: string, integer, decimal, boolean or duration", example = "string")
    val type: String,
    @field:Schema(description = "Whether a value has to be provided, because the scenario declares no default one")
    val required: Boolean,
    @field:Schema(description = "Default value as declared by the scenario, if any", required = false)
    val defaultValue: String = "",
    @field:Schema(description = "Purpose of the parameter, if any", required = false)
    val description: String = "",
    @field:Schema(description = "Whether the value is a secret")
    val secret: Boolean = false
)

/**
 * Entity to provide metadata of a directed acyclic graph for the head.
 */
@Introspected
@Serializable
@Schema(
    name = "DirectedAcyclicGraphSummary",
    title = "Directed acyclic graphs summary of the scenario of QALIPSIS, also designated as DAG",
    description = "A directed acyclic graphs contains a linear set of steps and structures the execution workflow of a scenario"
)
data class DirectedAcyclicGraphSummary(
    @field:Schema(
        description = "The name of the directed acyclic graph, unique in a scenario"
    )
    val name: DirectedAcyclicGraphName,
    @field:Schema(
        description = "Defines whether the DAG executes only singleton steps, such as poll steps for example"
    )
    val isSingleton: Boolean = false,
    @field:Schema(
        description = "Defines whether the DAG is linked to root of the scenario - true, or is following another DAG - false."
    )
    val isRoot: Boolean = false,
    @field:Schema(
        description = "Defines whether the DAG executes minions under load, implying that its steps can be executed a massive count of times"
    )
    val isUnderLoad: Boolean = false,
    @field:Schema(
        description = "The number of actual - whether declared in the scenario or technically created by QALIPSIS - steps contains in the DAG"
    )
    val numberOfSteps: Int = 0,
    @field:Schema(
        description = "Pairs of key/values that additionally describes the DAG"
    )
    val tags: Map<String, String> = emptyMap()
)
