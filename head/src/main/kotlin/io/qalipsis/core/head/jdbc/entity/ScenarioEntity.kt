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

package io.qalipsis.core.head.jdbc.entity

import io.micronaut.core.annotation.Introspected
import io.micronaut.data.annotation.GeneratedValue
import io.micronaut.data.annotation.Id
import io.micronaut.data.annotation.MappedEntity
import io.micronaut.data.annotation.Relation
import io.micronaut.data.annotation.TypeDef
import io.micronaut.data.annotation.Version
import io.micronaut.data.model.DataType
import io.micronaut.data.model.naming.NamingStrategies
import io.qalipsis.api.scenario.ScenarioSource
import io.qalipsis.core.campaigns.ScenarioParameterSummary
import io.qalipsis.core.campaigns.ScenarioSummary
import java.time.Instant
import jakarta.validation.constraints.Max
import jakarta.validation.constraints.NotBlank
import jakarta.validation.constraints.Positive
import jakarta.validation.constraints.Size

/**
 * Entity to encapsulate data of scenario table.
 *
 * @author rklymenko
 */
@MappedEntity("scenario", namingStrategy = NamingStrategies.UnderScoreSeparatedLowerCase::class)
data class ScenarioEntity(
    @field:Id
    @field:GeneratedValue(GeneratedValue.Type.SEQUENCE)
    override val id: Long,
    @field:Version
    override val version: Instant,
    val factoryId: Long,
    @field:NotBlank
    @field:Size(min = 2, max = 255)
    val name: String,
    val description: String? = null,
    @field:NotBlank
    @field:Size(min = 1, max = 255)
    val scenarioVersion: String,
    val builtAt: Instant,
    @field:Positive
    @field:Max(1000000)
    val defaultMinionsCount: Int,
    @field:Relation(value = Relation.Kind.ONE_TO_MANY, mappedBy = "scenarioId")
    val dags: List<DirectedAcyclicGraphEntity>,
    var enabled: Boolean,
    val source: ScenarioSource = ScenarioSource.CODE,
    @field:TypeDef(type = DataType.JSON)
    val parameters: Collection<ScenarioParameterEntity> = emptyList(),
    @field:TypeDef(type = DataType.JSON)
    val stepTypes: Collection<String> = emptyList()
) : VersionedEntity {

    constructor(
        factoryId: Long,
        scenarioName: String,
        scenarioDescription: String? = null,
        scenarioVersion: String,
        builtAt: Instant,
        defaultMinionsCount: Int,
        dags: List<DirectedAcyclicGraphEntity> = emptyList(),
        enabled: Boolean = true,
        source: ScenarioSource = ScenarioSource.CODE,
        parameters: Collection<ScenarioParameterEntity> = emptyList(),
        stepTypes: Collection<String> = emptyList()
    ) : this(
        id = -1,
        version = Instant.now(),
        factoryId = factoryId,
        name = scenarioName,
        description = scenarioDescription,
        scenarioVersion = scenarioVersion,
        builtAt = builtAt,
        defaultMinionsCount = defaultMinionsCount,
        dags = dags,
        enabled = enabled,
        source = source,
        parameters = parameters,
        stepTypes = stepTypes
    )

    fun toModel(): ScenarioSummary {
        return ScenarioSummary(
            name = name,
            description = description,
            version = scenarioVersion,
            builtAt = builtAt,
            minionsCount = defaultMinionsCount,
            directedAcyclicGraphs = dags.map(DirectedAcyclicGraphEntity::toModel),
            source = source,
            parameters = parameters.map(ScenarioParameterEntity::toModel),
            stepTypes = stepTypes.toSet(),
            // A scenario declared in a file has no workflow before it is built.
            verified = source != ScenarioSource.FILE || dags.isNotEmpty()
        )
    }
}

/**
 * Configuration parameter declared by a scenario, stored as JSON in the scenario.
 */
@Introspected
data class ScenarioParameterEntity(
    val key: String,
    val type: String,
    val required: Boolean,
    val defaultValue: String? = null,
    val description: String? = null,
    val secret: Boolean = false
) {

    fun toModel() = ScenarioParameterSummary(
        key = key,
        type = type,
        required = required,
        defaultValue = defaultValue.orEmpty(),
        description = description.orEmpty(),
        secret = secret
    )

    companion object {

        fun from(parameter: ScenarioParameterSummary) = ScenarioParameterEntity(
            key = parameter.key,
            type = parameter.type,
            required = parameter.required,
            defaultValue = parameter.defaultValue.ifEmpty { null },
            description = parameter.description.ifEmpty { null },
            secret = parameter.secret
        )
    }
}
