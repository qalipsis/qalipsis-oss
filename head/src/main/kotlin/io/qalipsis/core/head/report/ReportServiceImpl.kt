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

package io.qalipsis.core.head.report

import io.micronaut.context.annotation.Requires
import io.micronaut.data.model.Pageable
import io.micronaut.data.model.Sort
import io.micronaut.http.HttpStatus
import io.micronaut.http.exceptions.HttpStatusException
import io.qalipsis.api.Executors
import io.qalipsis.api.lang.IdGenerator
import io.qalipsis.api.logging.LoggerHelper.logger
import io.qalipsis.core.annotations.LogInput
import io.qalipsis.core.configuration.ExecutionEnvironments
import io.qalipsis.core.head.jdbc.entity.ReportDataComponentEntity
import io.qalipsis.core.head.jdbc.entity.Defaults
import io.qalipsis.core.head.jdbc.entity.ReportEntity
import io.qalipsis.core.head.jdbc.entity.ReportTaskEntity
import io.qalipsis.core.head.jdbc.repository.CampaignRepository
import io.qalipsis.core.head.jdbc.repository.DataSeriesRepository
import io.qalipsis.core.head.jdbc.repository.ReportDataComponentRepository
import io.qalipsis.core.head.jdbc.repository.ReportFileRepository
import io.qalipsis.core.head.jdbc.repository.ReportRepository
import io.qalipsis.core.head.jdbc.repository.ReportTaskRepository
import io.qalipsis.core.head.model.DataComponentCreationAndUpdateRequest
import io.qalipsis.core.head.model.DataComponentType
import io.qalipsis.core.head.model.DataTable
import io.qalipsis.core.head.model.DataTableCreationAndUpdateRequest
import io.qalipsis.core.head.model.Diagram
import io.qalipsis.core.head.model.DiagramCreationAndUpdateRequest
import io.qalipsis.core.head.model.Report
import io.qalipsis.core.head.model.ReportCreationAndUpdateRequest
import io.qalipsis.core.head.model.ReportTask
import io.qalipsis.core.head.model.ReportTaskStatus
import io.qalipsis.core.head.model.converter.ReportConverter
import io.qalipsis.core.head.security.TenantProvider
import io.qalipsis.core.head.security.UserProvider
import io.qalipsis.core.head.utils.SortingUtil
import io.qalipsis.core.head.utils.SqlFilterUtils.formatsFilters
import io.qalipsis.core.lifetime.ExitStatusException
import jakarta.inject.Named
import jakarta.inject.Singleton
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import java.time.Instant
import io.qalipsis.api.query.Page as QalipsisPage


/**
 * Default implementation of [ReportService] interface.
 *
 * @author Joël Valère
 */

@Singleton
@Requires(notEnv = [ExecutionEnvironments.TRANSIENT])
class ReportServiceImpl(
    private val reportRepository: ReportRepository,
    private val tenantProvider: TenantProvider,
    private val userProvider: UserProvider,
    private val campaignRepository: CampaignRepository,
    private val reportDataComponentRepository: ReportDataComponentRepository,
    private val dataSeriesRepository: DataSeriesRepository,
    private val idGenerator: IdGenerator,
    private val reportConverter: ReportConverter,
    private val reportTaskRepository: ReportTaskRepository,
    private val reportFileRepository: ReportFileRepository,
    private val reportGenerator: ReportGenerator,
    @Named(Executors.BACKGROUND_EXECUTOR_NAME) private val backgroundScope: CoroutineScope
) : ReportService {

    override suspend fun get(tenant: String, username: String, reference: String): Report {
        val currentUserId = requireNotNull(userProvider.findIdByUsername(username = username))
        val reportEntity = requireNotNull(
            reportRepository.findByTenantAndReferenceAndCreatorIdOrShare(
                tenant = tenant,
                reference = reference,
                creatorId = currentUserId
            )
        ) {
            REPORT_FETCH_DENY
        }
        return reportConverter.convertToModel(reportEntity)
    }

    override suspend fun create(
        tenant: String,
        creator: String,
        reportCreationAndUpdateRequest: ReportCreationAndUpdateRequest,
    ): Report {
        require(
            !reportRepository.existsByTenantReferenceAndDisplayNameAndIdNot(
                tenant,
                reportCreationAndUpdateRequest.displayName
            )
        ) {
            "A report named ${reportCreationAndUpdateRequest.displayName} already exists in your organization"
        }
        if (!reportCreationAndUpdateRequest.campaignKeys.isNullOrEmpty()) {
            val existingCampaignKeys =
                campaignRepository.findKeyByTenantAndKeyIn(tenant, reportCreationAndUpdateRequest.campaignKeys)
            require(existingCampaignKeys == reportCreationAndUpdateRequest.campaignKeys.toSet()) {
                REPORT_CAMPAIGN_KEYS_NOT_ALLOWED
            }
        }
        val creatorId = requireNotNull(userProvider.findIdByUsername(creator))
        checkDataSeriesInDataComponents(tenant, creatorId, reportCreationAndUpdateRequest.dataComponents.orEmpty())
        var createdReport = reportRepository.save(
            ReportEntity(
                reference = idGenerator.short(),
                tenantId = tenantProvider.findIdByReference(tenant),
                creatorId = creatorId,
                displayName = reportCreationAndUpdateRequest.displayName,
                description = reportCreationAndUpdateRequest.description,
                sharingMode = reportCreationAndUpdateRequest.sharingMode ?: SharingMode.READONLY,
                campaignKeys = reportCreationAndUpdateRequest.campaignKeys.orEmpty(),
                campaignNamesPatterns = reportCreationAndUpdateRequest.campaignNamesPatterns.orEmpty(),
                scenarioNamesPatterns = reportCreationAndUpdateRequest.scenarioNamesPatterns.orEmpty()
            )
        )
        if (!reportCreationAndUpdateRequest.dataComponents.isNullOrEmpty()) {
            createdReport = createdReport.let { saved ->
                saved.copy(
                    dataComponents = reportDataComponentRepository.saveAll(
                        reportCreationAndUpdateRequest.dataComponents.map {
                            toEntity(reportId = saved.id, tenant = tenant, dataComponentCreationAndUpdateRequest = it)
                        }
                    ).toList()
                )
            }
        }
        return reportConverter.convertToModel(createdReport)
    }

    override suspend fun update(
        tenant: String,
        username: String,
        reference: String,
        reportCreationAndUpdateRequest: ReportCreationAndUpdateRequest,
    ): Report {
        val currentUserId = requireNotNull(userProvider.findIdByUsername(username = username))
        val reportEntity = requireNotNull(
            reportRepository.getReportIfUpdatable(
                tenant = tenant,
                reference = reference,
                currentUserId
            )
        ) {
            REPORT_UPDATE_DENY
        }
        require(
            !reportRepository.existsByTenantReferenceAndDisplayNameAndIdNot(
                tenant,
                reportCreationAndUpdateRequest.displayName,
                reportEntity.id
            )
        ) {
            "A report named ${reportCreationAndUpdateRequest.displayName} already exists in your organization"
        }

        if (!reportCreationAndUpdateRequest.campaignKeys.isNullOrEmpty()) {
            val existingCampaignKeys =
                campaignRepository.findKeyByTenantAndKeyIn(tenant, reportCreationAndUpdateRequest.campaignKeys)
            require(existingCampaignKeys == reportCreationAndUpdateRequest.campaignKeys.toSet()) {
                REPORT_CAMPAIGN_KEYS_NOT_ALLOWED
            }
        }
        return if (isUpdateRequired(reportCreationAndUpdateRequest, reportEntity)) {
            checkDataSeriesInDataComponents(tenant, currentUserId, reportCreationAndUpdateRequest.dataComponents.orEmpty())
            reportDataComponentRepository.deleteByReportId(reportEntity.id)
            var updatedReport = reportRepository.update(
                reportEntity.copy(
                    tenantId = reportEntity.tenantId,
                    displayName = reportCreationAndUpdateRequest.displayName,
                    description = reportCreationAndUpdateRequest.description,
                    sharingMode = reportCreationAndUpdateRequest.sharingMode ?: reportEntity.sharingMode,
                    campaignKeys = reportCreationAndUpdateRequest.campaignKeys.orEmpty(),
                    campaignNamesPatterns = reportCreationAndUpdateRequest.campaignNamesPatterns.orEmpty(),
                    scenarioNamesPatterns = reportCreationAndUpdateRequest.scenarioNamesPatterns.orEmpty(),
                    dataComponents = emptyList()
                )
            )
            if (!reportCreationAndUpdateRequest.dataComponents.isNullOrEmpty()) {
                updatedReport = updatedReport.let { updated ->
                    val reportDataComponentEntities = reportCreationAndUpdateRequest.dataComponents.map {
                        toEntity(reportId = updated.id, tenant = tenant, dataComponentCreationAndUpdateRequest = it)
                    }
                    val dataComponents = reportDataComponentRepository.saveAll(
                        reportDataComponentEntities
                    ).toList()
                    updated.copy(
                        dataComponents = dataComponents
                    )
                }
            }
            reportConverter.convertToModel(updatedReport)
        } else {
            reportConverter.convertToModel(reportEntity)
        }
    }

    override suspend fun delete(tenant: String, username: String, references: Set<String>) {
        val currentUserId = requireNotNull(userProvider.findIdByUsername(username = username))
        val updatableReportsReferences =
            reportRepository.getUpdatableReportReferences(
                tenant = tenant,
                references = references,
                creatorId = currentUserId
            )
        val missingReferences = references - updatableReportsReferences.toSet()
        require(missingReferences.isEmpty()) { REPORT_DELETE_DENY }
        reportRepository.deleteAllByReference(updatableReportsReferences)
    }

    override suspend fun search(
        tenant: String,
        username: String,
        filters: Collection<String>,
        sort: String?,
        page: Int,
        size: Int,
    ): QalipsisPage<Report> {
        val sorting = sort?.let { SortingUtil.sort(ReportEntity::class, it) }
            ?: Sort.of(Sort.Order(ReportEntity::displayName.name))
        val pageable = Pageable.from(page, size, sorting)

        val reportIdsPage = if (filters.isNotEmpty()) {
            reportRepository.searchReports(tenant, username, filters.formatsFilters(), pageable)
        } else {
            reportRepository.searchReports(tenant, username, pageable)
        }
        val entities = reportRepository.findByIdIn(reportIdsPage.content).associateBy { it.id }
        return QalipsisPage(
            page = reportIdsPage.pageNumber,
            totalPages = reportIdsPage.totalPages,
            totalElements = reportIdsPage.totalSize,
            elements = reportIdsPage.content.mapNotNull { id -> entities[id] }
                .map { reportConverter.convertToModel(it) } // We are sure that the report exists.
        )
    }

    @LogInput
    override suspend fun render(tenant: String, creator: String, reference: String): ReportTask {
        val reportEntity = reportRepository.findByTenantAndReference(tenant, reference)
        require(isVisibleBy(reportEntity, creator)) { REPORT_FETCH_DENY }
        // This series is not created with the database: it only exists when it was added manually.
        val minionsCountSeries = listOfNotNull(
            dataSeriesRepository.findByTenantOrDefaultTenantAndReference(tenant, MINION_COUNT_DATA_SERIES_REFERENCE)
        )
        val updatedComponents = reportEntity.dataComponents.map { component ->
            component.copy(dataSeries = component.dataSeries + minionsCountSeries)
        }
        val report = reportEntity.copy(dataComponents = updatedComponents)

        val reportTask = reportTaskRepository.save(
            ReportTaskEntity(
                reportId = report.id,
                reference = idGenerator.short(),
                tenantReference = tenant,
                status = ReportTaskStatus.PENDING,
                creationTimestamp = Instant.now(),
                updateTimestamp = Instant.now(),
                creator = creator
            )
        )
        backgroundScope.launch {
            reportGenerator.processTaskGeneration(tenant, creator, reference, report, reportTask)
        }

        return reportTask.toModel()
    }

    private suspend fun isVisibleBy(report: ReportEntity, username: String) =
        report.sharingMode != SharingMode.NONE || report.creatorId == userProvider.findIdByUsername(username)

    @LogInput
    override suspend fun read(tenant: String, username: String, taskReference: String): DownloadFile {
        val reportTask =
            reportTaskRepository.findByTenantReferenceAndReference(
                tenant,
                taskReference
            )
        reportTask?.let {
            when (reportTask.status) {
                ReportTaskStatus.COMPLETED -> {
                    return reportFileRepository.retrieveReportFileByTenantAndReference(
                        tenant,
                        reportTask.id,
                        username
                    )?.let { DownloadFile(it.name, it.fileContent) }
                        ?: throw IllegalArgumentException("File not found")
                }

                ReportTaskStatus.FAILED -> {
                    throw ReportGenerationException("There was an error generating the file: ${reportTask.failureReason}")
                }

                else -> {
                    throw ExitStatusException(
                        HttpStatusException(
                            HttpStatus.UNPROCESSABLE_ENTITY,
                            "File still Processing"
                        ), 102
                    )
                }
            }
        } ?: throw IllegalArgumentException("Requested file not found")
    }

    /**
     * Converts a data component entity instance to data component creation and update model instance.
     */
    private fun toUpdateRequest(dataComponentEntity: ReportDataComponentEntity): DataComponentCreationAndUpdateRequest {

        return if (dataComponentEntity.type == Diagram.TYPE) {
            DiagramCreationAndUpdateRequest(dataSeriesReferences = dataComponentEntity.dataSeries.map { it.reference })
        } else {
            DataTableCreationAndUpdateRequest(dataSeriesReferences = dataComponentEntity.dataSeries.map { it.reference })
        }
    }

    /**
     * Check if update is require or not buy
     *
     * @param updateRequest the [ReportCreationAndUpdateRequest] instance set by user, for the update.
     * @param reportEntity existing report entity in database.
     */
    private fun isUpdateRequired(updateRequest: ReportCreationAndUpdateRequest, reportEntity: ReportEntity): Boolean {
        return ReportCreationAndUpdateRequest(
            displayName = reportEntity.displayName,
            description = reportEntity.description,
            sharingMode = reportEntity.sharingMode,
            campaignKeys = reportEntity.campaignKeys.toList(),
            campaignNamesPatterns = reportEntity.campaignNamesPatterns.toList(),
            scenarioNamesPatterns = reportEntity.scenarioNamesPatterns.toList(),
            dataComponents = reportEntity.dataComponents.map { toUpdateRequest(it) }
        ) != updateRequest.copy(
            sharingMode = updateRequest.sharingMode ?: reportEntity.sharingMode,
            campaignKeys = updateRequest.campaignKeys.orEmpty(),
            campaignNamesPatterns = updateRequest.campaignNamesPatterns.orEmpty(),
            scenarioNamesPatterns = updateRequest.scenarioNamesPatterns.orEmpty(),
            dataComponents = updateRequest.dataComponents.orEmpty()
        )
    }

    /**
     * Converts a data component instance to entity.
     */
    private suspend fun toEntity(
        reportId: Long,
        tenant: String,
        dataComponentCreationAndUpdateRequest: DataComponentCreationAndUpdateRequest,
    ): ReportDataComponentEntity {
        return if (dataComponentCreationAndUpdateRequest.type == Diagram.TYPE) {
            val diagram = dataComponentCreationAndUpdateRequest as DiagramCreationAndUpdateRequest
            toDataComponentEntity(reportId, Diagram.TYPE, tenant, diagram.dataSeriesReferences)
        } else {
            val dataTable = dataComponentCreationAndUpdateRequest as DataTableCreationAndUpdateRequest
            toDataComponentEntity(reportId, DataTable.TYPE, tenant, dataTable.dataSeriesReferences)
        }
    }

    /**
     * Checks that all the data series of the data components exist in the tenant or the default one, and can be
     * read by the user.
     */
    private suspend fun checkDataSeriesInDataComponents(
        tenant: String,
        userId: Long,
        dataComponents: Collection<DataComponentCreationAndUpdateRequest>,
    ) {
        val references = dataComponents.flatMap { component ->
            when (component) {
                is DiagramCreationAndUpdateRequest -> component.dataSeriesReferences
                else -> (component as DataTableCreationAndUpdateRequest).dataSeriesReferences
            }
        }.toSet()
        if (references.isNotEmpty()) {
            val readableReferences =
                dataSeriesRepository.findReadableReferences(tenant, listOf(tenant, Defaults.TENANT), userId, references)
            require(readableReferences.containsAll(references)) { REPORT_DATA_SERIES_NOT_ALLOWED }
        }
    }

    /**
     * Build a data component entity instance for a list of data series and type of component.
     */
    private suspend fun toDataComponentEntity(
        reportId: Long,
        type: DataComponentType,
        tenant: String,
        dataSeries: List<String>,
    ): ReportDataComponentEntity {
        val dataSeriesEntities = dataSeriesRepository.findAllByTenantAndReferences(tenant, dataSeries)
        return ReportDataComponentEntity(reportId = reportId, type = type, dataSeries = dataSeriesEntities)
    }

    companion object {
        const val REPORT_FETCH_DENY =
            "This report does not exist in your tenant or you do not have the permission to fetch it"
        const val REPORT_UPDATE_DENY =
            "This report does not exist in your tenant or you do not have the permission to update it"
        const val REPORT_DELETE_DENY =
            "This report does not exist in your tenant or you do not have the permission to delete it"
        const val REPORT_DATA_SERIES_NOT_ALLOWED =
            "Some selected data series of your data components cannot be found in your tenant. You can only add data series of your tenant in this report"
        const val REPORT_CAMPAIGN_KEYS_NOT_ALLOWED = "Not all specified campaign keys belong to the tenant"

        const val MINION_COUNT_DATA_SERIES_REFERENCE = "minions.count"

        val logger = logger()
    }
}