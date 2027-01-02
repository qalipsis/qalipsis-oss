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

package io.qalipsis.core.head.web

import io.micrometer.core.annotation.Timed
import io.micronaut.context.annotation.Requires
import io.micronaut.core.version.annotation.Version
import io.micronaut.http.annotation.Controller
import io.micronaut.http.annotation.Get
import io.micronaut.http.annotation.QueryValue
import io.micronaut.security.annotation.Secured
import io.micronaut.validation.Validated
import io.qalipsis.cluster.security.Permissions
import io.qalipsis.cluster.security.Tenant
import io.qalipsis.core.annotations.LogInput
import io.qalipsis.core.campaigns.ScenarioSummary
import io.qalipsis.core.configuration.ExecutionEnvironments
import io.qalipsis.core.head.factory.FactoryService
import io.swagger.v3.oas.annotations.Operation
import io.swagger.v3.oas.annotations.Parameter
import io.swagger.v3.oas.annotations.enums.ParameterIn
import io.swagger.v3.oas.annotations.responses.ApiResponse
import io.swagger.v3.oas.annotations.security.SecurityRequirement
import io.swagger.v3.oas.annotations.tags.Tag
import jakarta.annotation.Nullable
import jakarta.validation.constraints.NotBlank

@Requires(env = [ExecutionEnvironments.HEAD, ExecutionEnvironments.STANDALONE])
@Validated
@Controller("\${server.api-root}/scenarios")
@Version("1.0")
@Tag(name = "Scenario details")
class ScenarioController(
    private val factoryService: FactoryService
) {

    @Get
    @Operation(
        summary = "Retrieve scenarios",
        description = "Returns all scenarios available for the contextual tenant. Supports sorting by `name`, `default_minions_count`, or `enabled`. Add `:desc` to sort in descending order.",
        responses = [
            ApiResponse(responseCode = "200", description = "Scenarios retrieved successfully."),
            ApiResponse(responseCode = "400", description = "Invalid request parameters."),
            ApiResponse(responseCode = "401", description = "Missing permissions to execute the operation."),
        ],
        security = [
            SecurityRequirement(name = "JWT")
        ]
    )
    @Secured(Permissions.READ_SCENARIO)
    @Timed("scenarios-search")
    @LogInput
    suspend fun searchScenarios(
        @Parameter(
            name = "X-Tenant",
            description = "Contextual tenant.",
            required = true,
            `in` = ParameterIn.HEADER
        ) @NotBlank @Tenant tenant: String,
        @Parameter(
            description = "Sort field (`name`, `default_minions_count`, or `enabled`). Add `:desc` to sort in descending order.",
            required = false,
            `in` = ParameterIn.QUERY
        ) @Nullable @QueryValue sort: String?
    ): List<ScenarioSummary> {
        return factoryService.getAllActiveScenarios(tenant, sort).toList()
    }
}