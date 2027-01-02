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

import io.micronaut.core.annotation.Introspected
import io.swagger.v3.oas.annotations.media.Schema
import java.time.Instant
import jakarta.validation.constraints.Max
import jakarta.validation.constraints.NotBlank
import jakarta.validation.constraints.Positive
import jakarta.validation.constraints.Size

/**
 * External representation of a scenario.
 *
 * @author Eric Jessé
 */
@Introspected
@Schema(
    name = "Scenario details",
    title = "Details of a scenario to execute in campaigns"
)
data class Scenario(
    @field:Schema(description = "Last stored update of the scenario", required = true)
    val version: Instant,

    @field:NotBlank
    @field:Size(min = 2, max = 255)
    @field:Schema(description = "Display name of the scenario", required = true, example = "my-first-scenario")
    val name: String,

    @field:Positive
    @field:Max(1000000)
    @field:Schema(description = "Number of minions executed in the scenario", required = true, example = "100")
    val minionsCount: Int,

    @field:Schema(description = "Version of the scenario executed in the campaign", required = false, example = "1.2")
    val scenarioVersion: String? = null
)
