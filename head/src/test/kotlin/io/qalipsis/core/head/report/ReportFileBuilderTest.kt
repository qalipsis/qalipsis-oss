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

import assertk.all
import assertk.assertThat
import assertk.assertions.isEqualTo
import assertk.assertions.prop
import io.mockk.coEvery
import io.mockk.impl.annotations.InjectMockKs
import io.mockk.impl.annotations.MockK
import io.mockk.slot
import io.qalipsis.api.query.Page
import io.qalipsis.api.query.QueryAggregationOperator
import io.qalipsis.api.query.QueryClauseOperator
import io.qalipsis.api.report.ExecutionStatus
import io.qalipsis.api.report.TimeSeriesAggregationResult
import io.qalipsis.api.report.TimeSeriesMeter
import io.qalipsis.api.report.TimeSeriesValues
import io.qalipsis.core.head.jdbc.entity.DataSeriesEntity
import io.qalipsis.core.head.jdbc.entity.DataSeriesFilterEntity
import io.qalipsis.core.head.jdbc.entity.ReportDataComponentEntity
import io.qalipsis.core.head.jdbc.entity.ReportEntity
import io.qalipsis.core.head.jdbc.entity.ZoneEntity
import io.qalipsis.core.head.jdbc.repository.CampaignRepository
import io.qalipsis.core.head.jdbc.repository.CampaignsInstantsAndDuration
import io.qalipsis.core.head.jdbc.repository.ZoneRepository
import io.qalipsis.core.head.model.DataComponentType
import io.qalipsis.core.head.model.Zone
import io.qalipsis.test.coroutines.TestDispatcherProvider
import io.qalipsis.test.mockk.WithMockk
import kotlinx.coroutines.flow.flowOf
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.extension.RegisterExtension
import java.math.BigDecimal
import java.net.URL
import java.time.Duration
import java.time.Instant

@WithMockk
internal class ReportFileBuilderTest {
    @field:RegisterExtension
    val testDispatcherProvider = TestDispatcherProvider()

    @MockK
    private lateinit var timeSeriesDataQueryService: TimeSeriesDataQueryService

    @MockK
    private lateinit var zoneRepository: ZoneRepository

    @MockK
    private lateinit var campaignRepository: CampaignRepository

    @InjectMockKs
    private lateinit var reportFileBuilder: ReportFileBuilder

    private val zones = flowOf(
        ZoneEntity(
            key = "CAN",
            title = "canada",
            description = "This is US",
            imagePath = URL("https://a-z-animals.com/media/2022/12/canada-flag.jpg_s1024x1024wisk20cc9uxuIyIwh1CwOOdAJtjpf-aPClkQuwIJ4gqa_7QLt0.jpg")

        ),
        ZoneEntity(
            key = "SA",
            title = "southafrica",
            description = "This is SA",
            imagePath = URL("https://encrypted-tbn0.gstatic.com/images?q=tbn:ANd9GcTqn7alntSsK69xJRsSehEaeRjoh5XweLF9uQ&usqp=CAU")
        ),
        ZoneEntity(
           key =  "GER",
            title = "Frankfurt",
            description = "This is frankfurt",
            imagePath = URL("https://imgc.artprintimages.com/img/print/lantern-press-germany-country-flag-letterpress_u-l-q1jqoq50.jpg?background=f3f3f3")
        ),
        ZoneEntity(key = "DM", title = "Denmark", description = "This is Denmark", imagePath = null),
        ZoneEntity(key = "BAL", title = "Bali", description = "This is Bali", imagePath = null)
    )

    private val reportEntity = ReportEntity(
        tenantId = 42L,
        displayName = "current-report",
        reference = "qoi78wizened",
        creatorId = 4L,
        campaignKeys = listOf("key1", "key2"),
        campaignNamesPatterns = emptyList(),
        scenarioNamesPatterns = emptyList(),
        dataComponents = listOf(
            ReportDataComponentEntity(
                id = 1, type = DataComponentType.DIAGRAM, -1, listOf(
                    DataSeriesEntity(
                        reference = "data-series-1",
                        tenantId = -1,
                        creatorId = -1,
                        displayName = "data-series-1",
                        dataType = DataType.METERS,
                        valueName = "my-value",
                        color = "#FF0000",
                        filters = setOf(DataSeriesFilterEntity("minionsCount", QueryClauseOperator.IS, "1000")),
                        timeframeUnitMs = 10_000L,
                        fieldName = "my-field",
                        aggregationOperation = QueryAggregationOperator.AVERAGE,
                        displayFormat = "#000.000",
                        query = "This is the query",
                        colorOpacity = null
                    )
                )
            ),
            ReportDataComponentEntity(
                id = 2, type = DataComponentType.DATA_TABLE, -1, listOf(
                    DataSeriesEntity(
                        reference = "data-series-2",
                        tenantId = -1,
                        creatorId = -1,
                        displayName = "data-series-2",
                        dataType = DataType.EVENTS,
                        valueName = "my-value2",
                        color = "#FF0000",
                        filters = setOf(DataSeriesFilterEntity("minionsCount", QueryClauseOperator.IS, "1000")),
                        timeframeUnitMs = 10_000L,
                        fieldName = "my-field",
                        aggregationOperation = QueryAggregationOperator.AVERAGE,
                        displayFormat = "#000.000",
                        query = "This is the query",
                        colorOpacity = null
                    )
                )
            )
        )
    )

    @Test
    fun `should return a populated campaign report detail`() = testDispatcherProvider.runTest {
        //given
        coEvery { zoneRepository.findByTenantAndKeys(any(), any()) } returns listOf(
            ZoneEntity(key = "FR", title = "France", description = "This is France", imagePath = null),
            ZoneEntity(key = "EN", title = "England", description = "This is England", imagePath = null),
        )
        val aggregationResult = mapOf(
            "data-series-1" to listOf
                (
                TimeSeriesAggregationResult(
                    start = Instant.parse("2023-03-18T16:31:47.445312Z"),
                    elapsed = Duration.parse("PT2M27S"),
                    value = BigDecimal(40),
                    campaign = "campaign-1"
                ),
                TimeSeriesAggregationResult(
                    start = Instant.parse("2023-03-18T16:31:47.445312Z"),
                    elapsed = Duration.parse("PT2M57S"),
                    value = BigDecimal(431),
                    campaign = "campaign-2"
                )
            ),
            "data-series-2" to listOf
                (
                TimeSeriesAggregationResult(
                    start = Instant.parse("2023-03-18T16:31:47.445312Z"),
                    elapsed = Duration.parse("PT1M27S"),
                    value = BigDecimal(3113),
                    campaign = "campaign-1"
                ),
                TimeSeriesAggregationResult(
                    start = Instant.parse("2023-03-18T16:31:47.445312Z"),
                    elapsed = Duration.parse("PT59S"),
                    value = BigDecimal(2100),
                    campaign = "campaign-2"
                ),
            )
        ).mapValues { TimeSeriesValues(values = it.value) }
        val tableData = mapOf(
            "data-series-1" to Page(
                page = 1, totalPages = 1, totalElements = 2, elements = listOf(
                    TimeSeriesMeter(
                        name = "Requests Made Meter",
                        timestamp = Instant.parse("2023-03-18T16:31:47.445312Z"),
                        campaign = "Campaign-1",
                        scenario = "cassandra.poll.polling.all",
                        value = BigDecimal(89208),
                        duration = Duration.ofMinutes(3).minusSeconds(33),
                        tags = null,
                        type = "Magic"
                    )
                )
            ),
            "data-series-2" to Page(
                page = 1, totalPages = 1, totalElements = 2, elements = listOf(
                    TimeSeriesMeter(
                        name = "Active minions",
                        timestamp = Instant.parse("2023-03-18T13:01:07.445312Z"),
                        campaign = "Campaign-2",
                        scenario = null,
                        value = null,
                        duration = null,
                        tags = null,
                        type = "Magic"
                    )
                )
            )
        )
        val campaignReportData = CampaignReportData(
            name = "campaign-1",
            result = ExecutionStatus.ABORTED,
            startedMinions = 6,
            completedMinions = 5,
            successfulExecutions = 5,
            failedExecutions = 1,
            zones = setOf("GER", "DM"),
            executionTime = 15,
            start = null,
            campaignReportId = 1234L,
            campaignKey = "campaign1"
        )
        val campaignReportData2 = campaignReportData.copy(
            name = "campaign-2",
            result = ExecutionStatus.SUCCESSFUL,
            startedMinions = 46,
            completedMinions = 46,
            successfulExecutions = 25,
            failedExecutions = 21,
        )
        val tableDataResult = listOf(
            TimeSeriesMeter(
                name = "Requests Made Meter",
                timestamp = Instant.parse("2023-03-18T16:31:47.445312Z"),
                campaign = "Campaign-1",
                scenario = "cassandra.poll.polling.all",
                value = BigDecimal(89208),
                duration = Duration.ofMinutes(3).minusSeconds(33),
                tags = null,
                type = "Magic"
            ),
            TimeSeriesMeter(
                name = "Active minions",
                timestamp = Instant.parse("2023-03-18T13:01:07.445312Z"),
                campaign = "Campaign-2",
                scenario = null,
                value = null,
                duration = null,
                tags = null,
                type = "Magic"
            )
        )
        val campaignsInstantsAndDuration = CampaignsInstantsAndDuration(
            minStart = Instant.parse("2023-01-18T16:31:47.445312Z"),
            maxEnd = Instant.parse("2023-05-18T16:31:47.445312Z"),
            maxDurationSec = 42L
        )
        coEvery { timeSeriesDataQueryService.render(any(), any(), any()) } returns TimeSeriesQueryResult(aggregationResult)
        coEvery { timeSeriesDataQueryService.search(any(), any(), any()) } returns TimeSeriesQueryResult(tableData)
        coEvery { zoneRepository.findAll() } returns zones
        coEvery { campaignRepository.findInstantsAndDuration(any(), any()) } returns campaignsInstantsAndDuration

        //when
        val result = reportFileBuilder.populateCampaignReportDetail(
            reportEntity,
            "my-tenant",
            listOf(campaignReportData, campaignReportData2)
        )

        //then
        assertThat(result).all {
            prop(CampaignReportDetail::reportName).isEqualTo("current-report")
            prop(CampaignReportDetail::campaignReportData).isEqualTo(listOf(campaignReportData, campaignReportData2))
            prop(CampaignReportDetail::chartData).isEqualTo(
                listOf(
                    mapOf(
                        "data-series-1" to TimeSeriesValues(
                            values = listOf(
                            TimeSeriesAggregationResult(
                                start = Instant.parse("2023-03-18T16:31:47.445312Z"),
                                campaign = "campaign-1",
                                value = BigDecimal(40),
                                elapsed = Duration.parse("PT2M27S"),
                            ),
                            TimeSeriesAggregationResult(
                                elapsed = Duration.parse("PT2M57S"),
                                start = Instant.parse("2023-03-18T16:31:47.445312Z"),
                                campaign = "campaign-2",
                                value = BigDecimal(431),
                            )
                            )
                        ),
                        "data-series-2" to TimeSeriesValues(
                            values = listOf(
                            TimeSeriesAggregationResult(
                                start = Instant.parse("2023-03-18T16:31:47.445312Z"),
                                campaign = "campaign-1",
                                value = BigDecimal(3113),
                                elapsed = Duration.parse("PT1M27S"),
                            ),
                            TimeSeriesAggregationResult(
                                start = Instant.parse("2023-03-18T16:31:47.445312Z"),
                                campaign = "campaign-2",
                                value = BigDecimal(2100),
                                elapsed = Duration.parse("PT59S"),
                            )
                            )
                        )
                    ),
                )
            )
            prop(CampaignReportDetail::tableData).isEqualTo(listOf(tableDataResult))
        }
    }

    @Test
    fun `should resolve the zones of each campaign`() = testDispatcherProvider.runTest {
        //given
        val zoneKeys = slot<Collection<String>>()
        coEvery { zoneRepository.findByTenantAndKeys("my-tenant", capture(zoneKeys)) } returns listOf(
            ZoneEntity(key = "FR", title = "France", description = "This is France", imagePath = null),
        )
        coEvery { campaignRepository.findInstantsAndDuration(any(), any()) } returns CampaignsInstantsAndDuration(
            minStart = Instant.parse("2023-01-18T16:31:47.445312Z"),
            maxEnd = Instant.parse("2023-05-18T16:31:47.445312Z"),
            maxDurationSec = 42L
        )
        coEvery { timeSeriesDataQueryService.render(any(), any(), any()) } returns TimeSeriesQueryResult(emptyMap())
        coEvery { timeSeriesDataQueryService.search(any(), any(), any()) } returns TimeSeriesQueryResult(emptyMap())
        val campaignInFrance = CampaignReportData(
            name = "campaign-1",
            result = ExecutionStatus.SUCCESSFUL,
            startedMinions = 6,
            completedMinions = 5,
            successfulExecutions = 5,
            failedExecutions = 1,
            zones = setOf("FR"),
            executionTime = 15,
            start = null,
            campaignReportId = 1234L,
            campaignKey = "campaign1"
        )
        val campaignInUnknownZone = campaignInFrance.copy(name = "campaign-2", zones = setOf("GER"))

        //when
        reportFileBuilder.populateCampaignReportDetail(
            reportEntity,
            "my-tenant",
            listOf(campaignInFrance, campaignInUnknownZone)
        )

        //then
        assertThat(zoneKeys.captured.toSet()).isEqualTo(setOf("FR", "GER"))
        assertThat(campaignInFrance.resolvedZones).isEqualTo(
            setOf(Zone(key = "FR", title = "France", description = "This is France", imagePath = null))
        )
        assertThat(campaignInUnknownZone.resolvedZones).isEqualTo(emptySet<Zone>())
    }
}
