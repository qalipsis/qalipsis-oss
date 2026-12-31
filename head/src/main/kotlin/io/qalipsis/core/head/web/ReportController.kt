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
import io.micronaut.context.annotation.Requirements
import io.micronaut.context.annotation.Requires
import io.micronaut.core.version.annotation.Version
import io.micronaut.http.HttpHeaders
import io.micronaut.http.HttpResponse
import io.micronaut.http.HttpStatus
import io.micronaut.http.MediaType
import io.micronaut.http.annotation.Body
import io.micronaut.http.annotation.Controller
import io.micronaut.http.annotation.Delete
import io.micronaut.http.annotation.Get
import io.micronaut.http.annotation.PathVariable
import io.micronaut.http.annotation.Post
import io.micronaut.http.annotation.Produces
import io.micronaut.http.annotation.Put
import io.micronaut.http.annotation.QueryValue
import io.micronaut.http.annotation.Status
import io.micronaut.http.exceptions.HttpStatusException
import io.micronaut.security.annotation.Secured
import io.micronaut.security.authentication.Authentication
import io.micronaut.validation.Validated
import io.qalipsis.api.query.Page
import io.qalipsis.cluster.security.Permissions
import io.qalipsis.cluster.security.Tenant
import io.qalipsis.core.annotations.LogInput
import io.qalipsis.core.annotations.LogInputAndOutput
import io.qalipsis.core.configuration.ExecutionEnvironments
import io.qalipsis.core.head.model.Report
import io.qalipsis.core.head.model.ReportCreationAndUpdateRequest
import io.qalipsis.core.head.model.ReportTask
import io.qalipsis.core.head.report.ReportService
import io.qalipsis.core.head.web.ControllerUtils.asFilters
import io.qalipsis.core.head.web.handler.ErrorResponse
import io.qalipsis.core.lifetime.ExitStatusException
import io.swagger.v3.oas.annotations.Operation
import io.swagger.v3.oas.annotations.Parameter
import io.swagger.v3.oas.annotations.enums.ParameterIn
import io.swagger.v3.oas.annotations.responses.ApiResponse
import io.swagger.v3.oas.annotations.security.SecurityRequirement
import io.swagger.v3.oas.annotations.tags.Tag
import jakarta.validation.Valid
import jakarta.validation.constraints.Max
import jakarta.validation.constraints.NotBlank
import jakarta.validation.constraints.Positive
import jakarta.validation.constraints.PositiveOrZero

/**
 * @author Joël Valère
 */

@Validated
@Controller("\${server.api-root}/reports")
@Requirements(
    Requires(env = [ExecutionEnvironments.HEAD, ExecutionEnvironments.STANDALONE]),
    Requires(beans = [ReportService::class])
)
@Version("1.0")
@Tag(name = "Report management")
class ReportController(
    private val reportService: ReportService,
) {

    @Post
    @Operation(
        summary = "Create a report",
        description = "Creates a new report template containing analysis components for one or more campaigns.",
        responses = [
            ApiResponse(responseCode = "200", description = "Report created successfully."),
            ApiResponse(responseCode = "400", description = "Invalid request body or parameters."),
            ApiResponse(responseCode = "401", description = "Missing permissions to execute the operation."),
        ],
        security = [
            SecurityRequirement(name = "JWT")
        ]
    )
    @Secured(value = [Permissions.WRITE_REPORT])
    @Timed("report-create")
    @LogInputAndOutput
    suspend fun create(
        @Parameter(
            name = "X-Tenant",
            description = "Contextual tenant.",
            required = true,
            `in` = ParameterIn.HEADER
        ) @NotBlank @Tenant tenant: String,
        @Parameter(hidden = true) authentication: Authentication,
        @Body @Valid reportCreationAndUpdateRequest: ReportCreationAndUpdateRequest,
    ): Report {
        return reportService.create(
            tenant = tenant,
            creator = authentication.name,
            reportCreationAndUpdateRequest = reportCreationAndUpdateRequest
        )
    }

    @Get("/{reference}")
    @Operation(
        summary = "Retrieve a report",
        description = "Returns a single report template and all its details.",
        responses = [
            ApiResponse(responseCode = "200", description = "Report retrieved successfully."),
            ApiResponse(responseCode = "400", description = "Invalid request parameters."),
            ApiResponse(responseCode = "401", description = "Missing permissions to execute the operation."),
            ApiResponse(responseCode = "404", description = "Report not found."),
        ],
        security = [
            SecurityRequirement(name = "JWT")
        ]
    )
    @Secured(Permissions.READ_REPORT)
    @Timed("report-retrieve")
    @LogInputAndOutput
    suspend fun get(
        @Parameter(
            name = "X-Tenant",
            description = "Contextual tenant.",
            required = true,
            `in` = ParameterIn.HEADER
        ) @Tenant tenant: String,
        @Parameter(hidden = true) authentication: Authentication,
        @Parameter(
            description = "Reference of the report to retrieve.",
            required = true,
            `in` = ParameterIn.PATH
        ) @NotBlank @PathVariable reference: String,
    ): Report {
        return reportService.get(
            tenant = tenant,
            username = authentication.name,
            reference = reference
        )
    }

    @Put("/{reference}")
    @Operation(
        summary = "Update a report",
        description = "Updates an existing report template.",
        responses = [
            ApiResponse(responseCode = "200", description = "Report updated successfully."),
            ApiResponse(responseCode = "400", description = "Invalid request body or parameters."),
            ApiResponse(responseCode = "401", description = "Missing permissions to execute the operation."),
            ApiResponse(responseCode = "404", description = "Report not found."),
        ],
        security = [
            SecurityRequirement(name = "JWT")
        ]
    )
    @Secured(value = [Permissions.WRITE_REPORT])
    @Timed("report-update")
    @LogInputAndOutput
    suspend fun update(
        @Parameter(
            name = "X-Tenant",
            description = "Contextual tenant.",
            required = true,
            `in` = ParameterIn.HEADER
        ) @NotBlank @Tenant tenant: String,
        @Parameter(hidden = true) authentication: Authentication,
        @Parameter(
            description = "Reference of the report to update.",
            required = true,
            `in` = ParameterIn.PATH
        ) @PathVariable reference: String,
        @Body @Valid reportCreationAndUpdateRequest: ReportCreationAndUpdateRequest,
    ): Report {
        return reportService.update(
            tenant = tenant,
            username = authentication.name,
            reference = reference,
            reportCreationAndUpdateRequest = reportCreationAndUpdateRequest
        )
    }

    @Delete
    @Operation(
        summary = "Delete reports",
        description = "Deletes one or more existing report templates.",
        responses = [
            ApiResponse(responseCode = "204", description = "Reports deleted successfully."),
            ApiResponse(responseCode = "400", description = "Invalid request parameters."),
            ApiResponse(responseCode = "401", description = "Missing permissions to execute the operation."),
        ],
        security = [
            SecurityRequirement(name = "JWT")
        ]
    )
    @Secured(value = [Permissions.WRITE_REPORT])
    @Timed("report-delete")
    @Status(HttpStatus.ACCEPTED)
    @LogInputAndOutput
    suspend fun delete(
        @Parameter(
            name = "X-Tenant",
            description = "Contextual tenant.",
            required = true,
            `in` = ParameterIn.HEADER
        ) @NotBlank @Tenant tenant: String,
        @Parameter(hidden = true) authentication: Authentication,
        @Parameter(
            description = "References of the reports to delete; multiple references allowed, Example: report=w65dqw&report=1265fs2.",
            required = true,
            `in` = ParameterIn.QUERY
        ) @QueryValue("report") references: Set<@NotBlank String>,
    ) {
        reportService.delete(tenant = tenant, username = authentication.name, references = references)
    }

    @Get
    @Operation(
        summary = "Search reports",
        description = "Returns a page of reports matching the specified criteria.",
        responses = [
            ApiResponse(responseCode = "200", description = "Reports retrieved successfully."),
            ApiResponse(responseCode = "400", description = "Invalid request parameters."),
            ApiResponse(responseCode = "401", description = "Missing permissions to execute the operation."),
        ],
        security = [
            SecurityRequirement(name = "JWT")
        ]
    )
    @Secured(value = [Permissions.READ_REPORT])
    @Timed("reports-search")
    @LogInput
    suspend fun search(
        @Parameter(
            name = "X-Tenant",
            description = "Contextual tenant.",
            required = true,
            `in` = ParameterIn.HEADER
        ) @NotBlank @Tenant tenant: String,
        @Parameter(
            description = "Field to sort the results by.",
            required = false,
            `in` = ParameterIn.QUERY
        )
        @QueryValue("sort", defaultValue = "") sort: String,
        @Parameter(hidden = true) authentication: Authentication,
        @Parameter(
            description = "Comma-separated list of values to filter the reports.",
            required = false,
            `in` = ParameterIn.QUERY
        )
        @QueryValue("filter", defaultValue = "") filter: String,
        @Parameter(
            description = "Zero-based page index to retrieve.",
            required = false,
            `in` = ParameterIn.QUERY
        )
        @QueryValue("page", defaultValue = "0") @PositiveOrZero page: Int,
        @Parameter(
            description = "Number of reports per page.",
            required = false,
            `in` = ParameterIn.QUERY
        ) @QueryValue("size", defaultValue = "20") @Positive @Max(100) size: Int,
    ): Page<Report> {
        return reportService.search(
            tenant,
            authentication.name,
            filter.asFilters(),
            sort.takeUnless(String::isNullOrBlank),
            page,
            size
        )
    }

    @Post("/{reportReference}/render")
    @Operation(
        summary = "Render a report",
        description = "Generates a PDF report and returns a reference to the report task.",
        responses = [
            ApiResponse(responseCode = "200", description = "Report rendering task created successfully."),
            ApiResponse(responseCode = "400", description = "Invalid request parameters."),
            ApiResponse(responseCode = "401", description = "Missing permissions to execute the operation."),
            ApiResponse(responseCode = "404", description = "Report not found."),
        ],
        security = [
            SecurityRequirement(name = "JWT")
        ]
    )
    @Secured(value = [Permissions.READ_REPORT])
    @LogInputAndOutput
    suspend fun render(
        @Parameter(
            name = "X-Tenant",
            description = "Contextual tenant.",
            required = true,
            `in` = ParameterIn.HEADER
        ) @NotBlank @Tenant tenant: String,
        @Parameter(hidden = true) authentication: Authentication,
        @Parameter(
            description = "Reference of the report to render.",
            required = true,
            `in` = ParameterIn.PATH
        ) @NotBlank @PathVariable reportReference: String,
    ): ReportTask {
        return reportService.render(
            tenant,
            authentication.name,
            reportReference
        )
    }

    @Produces(MediaType.APPLICATION_OCTET_STREAM)
    @Get("/file/{taskReference}")
    @Operation(
        summary = "Download a report",
        description = "Returns the content of a generated report task.",
        responses = [
            ApiResponse(responseCode = "200", description = "Report downloaded successfully."),
            ApiResponse(responseCode = "400", description = "Invalid request parameters."),
            ApiResponse(responseCode = "401", description = "Missing permissions to execute the operation."),
            ApiResponse(responseCode = "404", description = "Report task not found."),
        ],
        security = [
            SecurityRequirement(name = "JWT")
        ]
    )
    @Secured(value = [Permissions.READ_REPORT])
    @LogInput
    suspend fun download(
        @Parameter(
            name = "X-Tenant",
            description = "Contextual tenant",
            required = true,
            `in` = ParameterIn.HEADER
        ) @NotBlank @Tenant tenant: String,
        @Parameter(hidden = true) authentication: Authentication,
        @Parameter(
            description = "Reference of the task to download.",
            required = true,
            `in` = ParameterIn.PATH
        ) @NotBlank @PathVariable taskReference: String,
    ): HttpResponse<ByteArray> {
        return try {
            val createdFile = reportService.read(
                tenant,
                authentication.name,
                taskReference
            )
            HttpResponse.ok(createdFile.content)
                .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=\"${createdFile.filename}\"")
                .contentType(MediaType.APPLICATION_PDF)
        } catch (e: ExitStatusException) {
            val cause = e.cause
            throw if (cause is HttpStatusException) {
                throw HttpStatusException(cause.status, ErrorResponse(cause.message ?: ""))
            } else {
                e
            }
        }
    }
}