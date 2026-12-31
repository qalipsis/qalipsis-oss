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

package io.qalipsis.core.head.model

import com.fasterxml.jackson.annotation.JsonCreator
import io.micronaut.core.annotation.Creator
import io.micronaut.core.annotation.Introspected
import io.qalipsis.api.constraints.PositiveOrZeroDuration
import io.qalipsis.api.context.ScenarioName
import io.qalipsis.core.head.campaign.scheduler.Scheduling
import io.qalipsis.core.head.model.configuration.ExternalExecutionProfileConfiguration
import io.swagger.v3.oas.annotations.media.Schema
import java.time.Duration
import java.time.Instant
import jakarta.validation.Valid
import jakarta.validation.constraints.Max
import jakarta.validation.constraints.Min
import jakarta.validation.constraints.NotBlank
import jakarta.validation.constraints.NotEmpty
import jakarta.validation.constraints.Positive
import jakarta.validation.constraints.PositiveOrZero
import jakarta.validation.constraints.Size

/**
 * Model to create a new campaign configuration.
 *
 * @author Palina Bril
 */
@Introspected
@Schema(
    name = "Describe the details of a campaign to execute",
    title = "Details for the campaign configuration to start a new campaign into QALIPSIS"
)
data class CampaignConfiguration(
    @field:Schema(description = "Name of the campaign", required = true)
    @field:NotBlank
    @field:Size(min = 3, max = 300)
    val name: String,

    @field:Schema(
        description = "Speed factor to apply on the execution profile, each strategy will apply it differently depending on its own implementation, defaults to 1.0",
        required = false,
        example = "1.0"
    )
    @field:Positive
    @field:Max(999)
    val speedFactor: Double = DEFAULT_SPEED_FACTOR,

    @field:Schema(
        description = "Time to wait before the first minion is executed, it should take the latency of the factories into consideration, defaults to 1000",
        required = false,
        example = "1000"
    )
    @field:PositiveOrZero
    @field:Max(15000)
    val startOffsetMs: Long = DEFAULT_START_OFFSET_MS,

    @field:Schema(
        description = "Limit duration of the whole campaign before it is aborted",
        required = false,
        example = "PT2M"
    )
    @field:PositiveOrZeroDuration
    val timeout: Duration? = null,

    @field:Schema(description = "Limit duration of the whole campaign before it is aborted", required = false)
    val hardTimeout: Boolean? = null,

    @field:Schema(
        description = "The map of the scenarios for the new campaign", required = true,
        example = """{"my-first-scenario": {"minionsCount": 100, "executionProfile": {"execution-profile": "STAGE", "stages": [{"minionsCount": 100, "rampUpDurationMs": 10000, "totalDurationMs": 60000, "resolutionMs": 100}], "completion": "GRACEFUL"}, "zones": {"fr": 40, "us": 20, "cn": 30}}}""",
    )
    @field:Valid
    @field:NotEmpty
    val scenarios: Map<@NotBlank ScenarioName, @Valid ScenarioRequest>,

    @field:Schema(description = "The instant of the next execution", required = true)
    val scheduledAt: Instant? = null,

    @field:Schema(description = "Configuration of the scheduling", required = true)
    val scheduling: Scheduling? = null
) {

    companion object {

        const val DEFAULT_SPEED_FACTOR = 1.0

        const val DEFAULT_START_OFFSET_MS = 1000L

        /**
         * Creates a [CampaignConfiguration] when it is deserialized, applying the default values of the fields
         * missing from the request: neither the introspection of the class nor Jackson apply the default values of
         * the Kotlin constructor.
         */
        @Creator
        @JsonCreator
        @JvmStatic
        fun create(
            name: String,
            speedFactor: Double?,
            startOffsetMs: Long?,
            timeout: Duration?,
            hardTimeout: Boolean?,
            scenarios: Map<ScenarioName, ScenarioRequest>,
            scheduledAt: Instant?,
            scheduling: Scheduling?
        ) = CampaignConfiguration(
            name = name,
            speedFactor = speedFactor ?: DEFAULT_SPEED_FACTOR,
            startOffsetMs = startOffsetMs ?: DEFAULT_START_OFFSET_MS,
            timeout = timeout,
            hardTimeout = hardTimeout,
            scenarios = scenarios,
            scheduledAt = scheduledAt,
            scheduling = scheduling
        )
    }
}

/**
 * Model to create a new scenario configuration.
 *
 * @author Palina Bril
 */
@Introspected
@Schema(
    name = "ScenarioConfiguration request",
    title = "Details for the scenario configuration to start a new campaign into QALIPSIS"
)
data class ScenarioRequest(
    @field:Schema(
        description = "Counts of minions that will be assigned to the scenario, when not defined by the execution profile",
        example = "100"
    )
    @field:Positive
    @field:Max(1000000)
    val minionsCount: Int,

    @field:Schema(
        description = "The configuration of the execution profile to execute a scenario",
        example = """{"profile": "STAGE", "stages": [{"minionsCount": 100, "rampUpDurationMs": 10000, "totalDurationMs": 60000, "resolutionMs": 100}], "completion": "GRACEFUL"}"""
    )
    @field:Valid
    val executionProfile: ExternalExecutionProfileConfiguration? = null,

    @field:Schema(description = "Distribution of the execution by zone", example = """{"fr": 40, "us": 20, "cn": 30}""")
    val zones: Map<@NotBlank String, @Min(1) @Max(100) Int>? = null,

    @field:Schema(
        description = "Values of the configuration properties of the scenario for this campaign only, declared by the scenario or free entries, taking precedence over the defaults declared by the scenario and the configuration of the factories",
        example = """{"target.url": "https://shop.example.com", "load.minions": "200"}"""
    )
    val configuration: Map<@NotBlank String, String>? = null
)