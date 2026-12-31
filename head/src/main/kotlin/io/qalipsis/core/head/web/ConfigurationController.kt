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
import io.micronaut.security.annotation.Secured
import io.micronaut.security.rules.SecurityRule
import io.micronaut.validation.Validated
import io.qalipsis.cluster.security.Permissions
import io.qalipsis.cluster.security.SecurityConfiguration
import io.qalipsis.cluster.security.Tenant
import io.qalipsis.core.annotations.LogInputAndOutput
import io.qalipsis.core.configuration.ExecutionEnvironments
import io.qalipsis.core.head.campaign.CampaignConfigurationProvider
import io.qalipsis.core.head.model.DefaultValuesCampaignConfiguration
import io.swagger.v3.oas.annotations.Operation
import io.swagger.v3.oas.annotations.media.Content
import io.swagger.v3.oas.annotations.media.Schema
import io.swagger.v3.oas.annotations.Parameter
import io.swagger.v3.oas.annotations.enums.ParameterIn
import io.swagger.v3.oas.annotations.responses.ApiResponse
import io.swagger.v3.oas.annotations.security.SecurityRequirement
import io.swagger.v3.oas.annotations.tags.Tag
import jakarta.validation.constraints.NotBlank


/**
 * Controller for REST calls related to retrieving the configuration, for example, security configuration.
 *
 * @author Palina Bril
 */
@Validated
@Controller("\${server.api-root}/configuration")
@Requires(env = [ExecutionEnvironments.HEAD, ExecutionEnvironments.STANDALONE])
@Version("1.0")
@Tag(name = "Configuration management")
class ConfigurationController(
    private val securityConfiguration: SecurityConfiguration,
    private val campaignConfigurationProvider: CampaignConfigurationProvider,
) {

    /**
     * REST endpoint to get security configuration.
     */
    @Get("/security")
    @Operation(
        summary = "Retrieve security configuration",
        description = "Returns the security strategy and its configuration to be applied in the frontend.",
        responses = [
            ApiResponse(
                responseCode = "200",
                description = "Security configuration retrieved successfully.",
                content = [Content(schema = Schema(implementation = SecurityConfiguration::class))]
            )
        ]
    )
    @Secured(SecurityRule.IS_ANONYMOUS)
    @Timed("configuration-security")
    @LogInputAndOutput
    // The declared type is the one Micronaut serializes: Any lets the editions return their own security configurations,
    // with their own type identifiers.
    suspend fun retrieveSecurity(): Any = securityConfiguration

    /**
     * REST endpoint to return the default and validation values to create a new campaign.
     */
    @Get("/campaign")
    @Operation(
        summary = "Retrieve default and validation values for a new campaign",
        description = "Returns the default and validation values required to create a new campaign.",
        responses = [
            ApiResponse(
                responseCode = "200",
                description = "Default and validation values retrieved successfully."
            ),
            ApiResponse(responseCode = "400", description = "Invalid request parameters."),
            ApiResponse(responseCode = "401", description = "Missing permissions to execute the operation"),
        ],
        security = [
            SecurityRequirement(name = "JWT")
        ]
    )
    @Secured(Permissions.WRITE_CAMPAIGN)
    @Timed("configuration-campaign")
    @LogInputAndOutput
    suspend fun campaign(
        @Parameter(
            name = "X-Tenant",
            description = "Contextual tenant.",
            required = true,
            `in` = ParameterIn.HEADER
        ) @NotBlank @Tenant tenant: String
    ): DefaultValuesCampaignConfiguration {
        return campaignConfigurationProvider.retrieveCampaignConfigurationDetails(tenant)
    }
}