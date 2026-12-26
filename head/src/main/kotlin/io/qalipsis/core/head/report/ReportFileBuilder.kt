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

import io.aerisconsulting.catadioptre.KTestable
import io.qalipsis.api.report.TimeSeriesRecord
import io.qalipsis.api.report.TimeSeriesValues
import io.qalipsis.core.head.jdbc.entity.ReportDataComponentEntity
import io.qalipsis.core.head.jdbc.entity.ReportEntity
import io.qalipsis.core.head.jdbc.repository.CampaignRepository
import io.qalipsis.core.head.jdbc.repository.CampaignsInstantsAndDuration
import io.qalipsis.core.head.jdbc.repository.ZoneRepository
import io.qalipsis.core.head.model.DataComponentType
import jakarta.inject.Singleton

/**
 * Handles collation of properties used in assembling a report file.
 *
 * @author Francisca Eze
 */
@Singleton
class ReportFileBuilder(
    private val timeSeriesDataQueryService: TimeSeriesDataQueryService,
    private val zoneRepository: ZoneRepository,
    private val campaignRepository: CampaignRepository,
) {
    /**
     * Assemble other parts of the data needed to construct a report.
     *
     * @param report instance of the [ReportEntity] from which to populate report file
     * @param tenant reference of the tenant owning the report
     * @param campaignReportData data class which contains all report data
     */
    suspend fun populateCampaignReportDetail(
        report: ReportEntity,
        tenant: String,
        campaignReportData: Collection<CampaignReportData>,
    ): CampaignReportDetail {
        val zoneKeys = campaignReportData.flatMapTo(mutableSetOf()) { it.zones }
        val zonesByKey = if (zoneKeys.isEmpty()) {
            emptyMap()
        } else {
            zoneRepository.findByTenantAndKeys(tenant, zoneKeys).associate { it.key to it.toModel() }
        }
        campaignReportData.forEach { campaign ->
            campaign.resolvedZones = campaign.zones.mapNotNull { zonesByKey[it] }.toSet()
        }
        val tableData = mutableListOf<Collection<TimeSeriesRecord>>()
        val chartData = mutableListOf<Map<String, TimeSeriesValues>>()
        report.dataComponents.forEach { fetchDataByComponentType(tenant, report, it, tableData, chartData) }

        return CampaignReportDetail(
            reportName = report.displayName,
            campaignReportData = campaignReportData,
            tableData = tableData,
            chartData = chartData
        )
    }

    /**
     *  Fetches the needed time-series data for report charts or report tables.
     *
     *  @param tenant reference of the tenant owning the campaign
     *  @param report current [ReportEntity] to be displayed
     *  @param reportDataComponentEntity specifies the data component type
     *  @param tableData holds a collection of information needed to populate report tables
     *  @param chartData holds a collection of information needed to populate report chart
     */
    @KTestable
    private suspend fun fetchDataByComponentType(
        tenant: String,
        report: ReportEntity,
        reportDataComponentEntity: ReportDataComponentEntity,
        tableData: MutableCollection<Collection<TimeSeriesRecord>>,
        chartData: MutableCollection<Map<String, TimeSeriesValues>>
    ) {
        val campaignReferences = report.campaignKeys.ifEmpty { report.campaignNamesPatterns }
        val dataSeries = reportDataComponentEntity.dataSeries.mapNotNull { it?.reference }.toSet()
        val campaignRange = campaignRepository.findInstantsAndDuration(tenant, report.campaignKeys)
        when (reportDataComponentEntity.type) {
            DataComponentType.DATA_TABLE -> tableData.add(
                fetchTableData(
                    tenant,
                    dataSeries,
                    campaignReferences,
                    report,
                    campaignRange!!
                )
            )

            DataComponentType.DIAGRAM -> chartData.add(
                fetchChartData(
                    tenant,
                    campaignReferences,
                    report,
                    dataSeries,
                    campaignRange!!
                )
            )
        }
    }

    /**
     * Fetches data from [TimeSeriesDataQueryService] to be used in populating report tables.
     */
    @KTestable
    private suspend fun fetchTableData(
        tenant: String,
        dataSeries: Set<String>,
        campaignReferences: Collection<String>,
        report: ReportEntity,
        campaignRange: CampaignsInstantsAndDuration
    ): List<TimeSeriesRecord> {
        val dataQueryExecutionRequest = DataRetrievalQueryExecutionRequest(
            tenant,
            campaignReferences.toSet(),
            report.scenarioNamesPatterns.toSet(),
            emptySet(),
            campaignRange.minStart!!,
            campaignRange.maxEnd!!
        )
        return timeSeriesDataQueryService
            .search(tenant, dataSeries, dataQueryExecutionRequest)
            .data.values.flatMap { it.elements }
    }

    /**
     * Fetches data from [TimeSeriesDataQueryService] to be used in populating chart tables.
     */
    @KTestable
    private suspend fun fetchChartData(
        tenant: String,
        campaignReferences: Collection<String>,
        report: ReportEntity,
        dataSeries: Set<String>,
        campaignRange: CampaignsInstantsAndDuration
    ): Map<String, TimeSeriesValues> {
        val aggregationQueryRequest = AggregationQueryExecutionRequest(
            tenant = tenant,
            campaignsReferences = campaignReferences.toSet(),
            scenariosNames = report.scenarioNamesPatterns.toSet(),
            from = campaignRange.minStart,
            until = campaignRange.maxEnd,
        )
        return timeSeriesDataQueryService.render(tenant, dataSeries, aggregationQueryRequest).data
    }
}