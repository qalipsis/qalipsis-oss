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
import assertk.assertions.containsExactlyInAnyOrder
import assertk.assertions.isEqualTo
import assertk.assertions.isNull
import assertk.assertions.isSameInstanceAs
import assertk.assertions.prop
import io.mockk.coEvery
import io.mockk.coVerifyOrder
import io.mockk.confirmVerified
import io.mockk.every
import io.mockk.impl.annotations.InjectMockKs
import io.mockk.impl.annotations.MockK
import io.mockk.impl.annotations.SpyK
import io.mockk.mockk
import io.qalipsis.api.query.AggregationQueryExecutionContext
import io.qalipsis.api.query.DataRetrievalQueryExecutionContext
import io.qalipsis.api.query.Page
import io.qalipsis.api.report.TimeSeriesDataProvider
import io.qalipsis.api.report.TimeSeriesRecord
import io.qalipsis.api.report.TimeSeriesValues
import io.qalipsis.core.head.jdbc.repository.CampaignRepository
import io.qalipsis.core.head.jdbc.repository.CampaignsInstantsAndDuration
import io.qalipsis.core.head.jdbc.repository.DataSeriesRepository
import io.qalipsis.core.head.security.UserProvider
import io.qalipsis.core.head.report.catadioptre.calculateMinimumAggregationTimeframe
import io.qalipsis.core.head.report.catadioptre.sanitizeAggregationRequest
import io.qalipsis.core.head.report.catadioptre.sanitizeRetrievalRequest
import io.qalipsis.test.coroutines.TestDispatcherProvider
import io.qalipsis.test.mockk.WithMockk
import io.qalipsis.test.mockk.coVerifyOnce
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.junit.jupiter.api.extension.RegisterExtension
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.CsvSource
import java.time.Duration
import java.time.Instant

@WithMockk
internal class TimeSeriesDataQueryServiceImplTest {

    @RegisterExtension
    val testDataProvider = TestDispatcherProvider()

    @MockK
    private lateinit var timeSeriesDataProvider: TimeSeriesDataProvider

    @MockK
    private lateinit var dataSeriesRepository: DataSeriesRepository

    @MockK
    private lateinit var campaignRepository: CampaignRepository

    @MockK
    private lateinit var userProvider: UserProvider

    @InjectMockKs
    @SpyK(recordPrivateCalls = true)
    private lateinit var timeSeriesDataQueryService: TimeSeriesDataQueryServiceImpl

    @Test
    internal fun `should not aggregate when there is no data series with prepared query`() = testDataProvider.runTest {
        // given
        coEvery {
            dataSeriesRepository.findAllByTenantAndReferences(
                "my-tenant",
                setOf("ds-1", "ds-2")
            )
        } returns listOf(
            mockk { every { query } returns null }
        )

        // when
        val result = timeSeriesDataQueryService.render("my-tenant", setOf("ds-1", "ds-2"), mockk())

        // then
        assertThat(result).all {
            prop(TimeSeriesQueryResult<*>::data).isEqualTo(emptyMap<String, Any>())
            prop(TimeSeriesQueryResult<*>::appliedWindow).isNull()
        }
        coVerifyOnce { dataSeriesRepository.findAllByTenantAndReferences("my-tenant", setOf("ds-1", "ds-2")) }
        confirmVerified(dataSeriesRepository, campaignRepository, timeSeriesDataProvider)
    }

    @Test
    internal fun `should not aggregate when there are data series with prepared query but no campaign`() =
        testDataProvider.runTest {
            // given
            coEvery {
                dataSeriesRepository.findAllByTenantAndReferences(
                    "my-tenant",
                    setOf("ds-1", "ds-2")
                )
            } returns listOf(
                mockk { every { query } returns "my-query" }
            )
            coEvery {
                campaignRepository.findInstantsAndDuration(
                    "my-tenant",
                    setOf("camp-1", "camp-2")
                )
            } returns CampaignsInstantsAndDuration(null, null, null)

            // when
            val result = timeSeriesDataQueryService.render("my-tenant", setOf("ds-1", "ds-2"), mockk {
                every { campaignsReferences } returns setOf("camp-1", "camp-2")
            })

            // then
            assertThat(result).all {
                prop(TimeSeriesQueryResult<*>::data).isEqualTo(emptyMap<String, Any>())
                prop(TimeSeriesQueryResult<*>::appliedWindow).isNull()
            }
            coVerifyOrder {
                dataSeriesRepository.findAllByTenantAndReferences("my-tenant", setOf("ds-1", "ds-2"))
                campaignRepository.findInstantsAndDuration("my-tenant", setOf("camp-1", "camp-2"))
            }
            confirmVerified(dataSeriesRepository, campaignRepository, timeSeriesDataProvider)
        }

    @Test
    internal fun `should sanitize the context and aggregate data when data series and campaigns are found`() =
        testDataProvider.runTest {
            // given
            coEvery {
                dataSeriesRepository.findAllByTenantAndReferences(
                    "my-tenant",
                    setOf("ds-1", "ds-2")
                )
            } returns listOf(
                mockk {
                    every { reference } returns "ref-1"
                    every { query } returns "my-query-1"
                },
                mockk {
                    every { reference } returns "ref-2"
                    every { query } returns "my-query-2"
                }
            )
            val campaignsInstantsAndDuration = CampaignsInstantsAndDuration(
                minStart = Instant.now() - Duration.ofMinutes(3), maxEnd = Instant.now(), maxDurationSec = 6_000
            )
            coEvery {
                campaignRepository.findInstantsAndDuration(
                    "my-tenant",
                    setOf("camp-1", "camp-2")
                )
            } returns campaignsInstantsAndDuration
            val aggregationResult = mockk<Map<String, TimeSeriesValues>>()
            coEvery { timeSeriesDataProvider.executeAggregations(any(), any()) } returns aggregationResult
            val providedRequest = mockk<AggregationQueryExecutionRequest> {
                every { campaignsReferences } returns setOf("camp-1", "camp-2")
            }
            val appliedFrom = Instant.now() - Duration.ofMinutes(2)
            val appliedUntil = Instant.now() - Duration.ofMinutes(1)
            val sanitizedAggregationContext = mockk<AggregationQueryExecutionContext> {
                every { from } returns appliedFrom
                every { until } returns appliedUntil
                every { aggregationTimeframe } returns Duration.ofSeconds(30)
            }
            coEvery {
                timeSeriesDataQueryService["sanitizeAggregationRequest"](
                    refEq(providedRequest),
                    refEq(campaignsInstantsAndDuration)
                )
            } returns sanitizedAggregationContext

            // when
            val result = timeSeriesDataQueryService.render("my-tenant", setOf("ds-1", "ds-2"), providedRequest)

            // then
            assertThat(result).all {
                prop(TimeSeriesQueryResult<*>::data).isSameInstanceAs(aggregationResult)
                prop(TimeSeriesQueryResult<*>::appliedWindow).isEqualTo(
                    AppliedTimeWindow(appliedFrom, appliedUntil, Duration.ofSeconds(30))
                )
            }
            coVerifyOrder {
                dataSeriesRepository.findAllByTenantAndReferences("my-tenant", setOf("ds-1", "ds-2"))
                campaignRepository.findInstantsAndDuration("my-tenant", setOf("camp-1", "camp-2"))
                timeSeriesDataQueryService["sanitizeAggregationRequest"](
                    refEq(providedRequest),
                    refEq(campaignsInstantsAndDuration)
                )
                timeSeriesDataProvider.executeAggregations(
                    mapOf("ref-1" to "my-query-1", "ref-2" to "my-query-2"),
                    refEq(sanitizedAggregationContext)
                )
            }
            confirmVerified(dataSeriesRepository, campaignRepository, timeSeriesDataProvider)
        }

    @Test
    internal fun `should replace the start of aggregation context when too early`() {
        // given
        val start = Instant.now() - Duration.ofMinutes(2)
        val end = Instant.now()
        val timeFrame = Duration.ofSeconds(1)
        val request = AggregationQueryExecutionRequest(
            tenant = "my-tenant",
            campaignsReferences = setOf("camp-1", "camp-2"),
            scenariosNames = setOf("scen-1", "scen-2"),
            zones = setOf("zone-1", "zone-2"),
            from = start,
            until = end,
            aggregationTimeframe = timeFrame
        )
        val campaignsInstantsAndDuration = CampaignsInstantsAndDuration(
            minStart = start.plusMillis(1), maxEnd = end.plusMillis(1), maxDurationSec = 120
        )

        // when
        val result = timeSeriesDataQueryService.sanitizeAggregationRequest(request, campaignsInstantsAndDuration)

        // then
        assertThat(result).all {
            prop(AggregationQueryExecutionContext::tenant).isEqualTo("my-tenant")
            prop(AggregationQueryExecutionContext::campaignsReferences).containsExactlyInAnyOrder("camp-1", "camp-2")
            prop(AggregationQueryExecutionContext::scenariosNames).containsExactlyInAnyOrder("scen-1", "scen-2")
            prop(AggregationQueryExecutionContext::zones).containsExactlyInAnyOrder("zone-1", "zone-2")
            prop(AggregationQueryExecutionContext::from).isEqualTo(start.plusMillis(1))
            prop(AggregationQueryExecutionContext::until).isEqualTo(end)
            prop(AggregationQueryExecutionContext::aggregationTimeframe).isEqualTo(timeFrame)
        }
    }

    @Test
    internal fun `should replace the end of aggregation context when too late`() {
        // given
        val start = Instant.now() - Duration.ofMinutes(2)
        val end = Instant.now()
        val timeFrame = Duration.ofSeconds(1)
        val request = AggregationQueryExecutionRequest(
            tenant = "my-tenant",
            campaignsReferences = setOf("camp-1", "camp-2"),
            scenariosNames = setOf("scen-1", "scen-2"),
            zones = setOf("zone-1", "zone-2"),
            from = start,
            until = end,
            aggregationTimeframe = timeFrame
        )
        val campaignsInstantsAndDuration = CampaignsInstantsAndDuration(
            minStart = start.minusMillis(1), maxEnd = end.minusMillis(1), maxDurationSec = 120
        )

        // when
        val result = timeSeriesDataQueryService.sanitizeAggregationRequest(request, campaignsInstantsAndDuration)

        // then
        assertThat(result).all {
            prop(AggregationQueryExecutionContext::tenant).isEqualTo("my-tenant")
            prop(AggregationQueryExecutionContext::campaignsReferences).containsExactlyInAnyOrder("camp-1", "camp-2")
            prop(AggregationQueryExecutionContext::scenariosNames).containsExactlyInAnyOrder("scen-1", "scen-2")
            prop(AggregationQueryExecutionContext::zones).containsExactlyInAnyOrder("zone-1", "zone-2")
            prop(AggregationQueryExecutionContext::from).isEqualTo(start)
            prop(AggregationQueryExecutionContext::until).isEqualTo(end.minusMillis(1))
            prop(AggregationQueryExecutionContext::aggregationTimeframe).isEqualTo(timeFrame)
        }
    }

    @Test
    internal fun `should replace the timeframe of aggregation context when too low`() {
        // given
        val start = Instant.now() - Duration.ofMinutes(2)
        val end = Instant.now()
        val timeFrame = Duration.ofMillis(1)
        val request = AggregationQueryExecutionRequest(
            tenant = "my-tenant",
            campaignsReferences = setOf("camp-1", "camp-2"),
            scenariosNames = setOf("scen-1", "scen-2"),
            zones = setOf("zone-1", "zone-2"),
            from = start,
            until = end,
            aggregationTimeframe = timeFrame
        )
        val campaignsInstantsAndDuration = CampaignsInstantsAndDuration(
            minStart = start.minusMillis(1), maxEnd = end.plusMillis(1), maxDurationSec = 120
        )

        // when
        val result = timeSeriesDataQueryService.sanitizeAggregationRequest(request, campaignsInstantsAndDuration)

        // then
        assertThat(result).all {
            prop(AggregationQueryExecutionContext::tenant).isEqualTo("my-tenant")
            prop(AggregationQueryExecutionContext::campaignsReferences).containsExactlyInAnyOrder("camp-1", "camp-2")
            prop(AggregationQueryExecutionContext::scenariosNames).containsExactlyInAnyOrder("scen-1", "scen-2")
            prop(AggregationQueryExecutionContext::zones).containsExactlyInAnyOrder("zone-1", "zone-2")
            prop(AggregationQueryExecutionContext::from).isEqualTo(start)
            prop(AggregationQueryExecutionContext::until).isEqualTo(end)
            prop(AggregationQueryExecutionContext::aggregationTimeframe).isEqualTo(Duration.ofSeconds(1))
        }
    }

    @Test
    internal fun `should set values of the aggregation context when missing`() {
        // given
        val start = Instant.now() - Duration.ofMinutes(2)
        val end = Instant.now()
        val request = AggregationQueryExecutionRequest(
            tenant = "my-tenant",
            campaignsReferences = setOf("camp-1", "camp-2"),
            scenariosNames = setOf("scen-1", "scen-2"),
            zones = setOf("zone-1", "zone-2"),
            from = null,
            until = null,
            aggregationTimeframe = null
        )
        val campaignsInstantsAndDuration = CampaignsInstantsAndDuration(
            minStart = start, maxEnd = end, maxDurationSec = 120
        )

        // when
        val result = timeSeriesDataQueryService.sanitizeAggregationRequest(request, campaignsInstantsAndDuration)

        // then
        assertThat(result).all {
            prop(AggregationQueryExecutionContext::tenant).isEqualTo("my-tenant")
            prop(AggregationQueryExecutionContext::campaignsReferences).containsExactlyInAnyOrder("camp-1", "camp-2")
            prop(AggregationQueryExecutionContext::scenariosNames).containsExactlyInAnyOrder("scen-1", "scen-2")
            prop(AggregationQueryExecutionContext::zones).containsExactlyInAnyOrder("zone-1", "zone-2")
            prop(AggregationQueryExecutionContext::from).isEqualTo(start)
            prop(AggregationQueryExecutionContext::until).isEqualTo(end)
            prop(AggregationQueryExecutionContext::aggregationTimeframe).isEqualTo(Duration.ofSeconds(1))
        }
    }

    @Test
    internal fun `should keep the aggregation context when values are within the limits`() {
        // given
        val start = Instant.now() - Duration.ofMinutes(2)
        val end = Instant.now()
        val timeFrame = Duration.ofSeconds(1)
        val request = AggregationQueryExecutionRequest(
            tenant = "my-tenant",
            campaignsReferences = setOf("camp-1", "camp-2"),
            scenariosNames = setOf("scen-1", "scen-2"),
            zones = setOf("zone-1", "zone-2"),
            from = start,
            until = end,
            aggregationTimeframe = timeFrame
        )
        val campaignsInstantsAndDuration = CampaignsInstantsAndDuration(
            minStart = start.minusMillis(1), maxEnd = end.plusMillis(1), maxDurationSec = 120
        )

        // when
        val result = timeSeriesDataQueryService.sanitizeAggregationRequest(request, campaignsInstantsAndDuration)

        // then
        assertThat(result).all {
            prop(AggregationQueryExecutionContext::tenant).isEqualTo("my-tenant")
            prop(AggregationQueryExecutionContext::campaignsReferences).containsExactlyInAnyOrder("camp-1", "camp-2")
            prop(AggregationQueryExecutionContext::scenariosNames).containsExactlyInAnyOrder("scen-1", "scen-2")
            prop(AggregationQueryExecutionContext::zones).containsExactlyInAnyOrder("zone-1", "zone-2")
            prop(AggregationQueryExecutionContext::from).isEqualTo(start)
            prop(AggregationQueryExecutionContext::until).isEqualTo(end)
            prop(AggregationQueryExecutionContext::aggregationTimeframe).isEqualTo(timeFrame)
        }
    }

    @Test
    internal fun `should not retrieve when there is no data series with prepared query`() = testDataProvider.runTest {
        // given
        coEvery {
            dataSeriesRepository.findAllByTenantAndReferences(
                "my-tenant",
                setOf("ds-1", "ds-2")
            )
        } returns listOf(
            mockk { every { query } returns null }
        )

        // when
        val result = timeSeriesDataQueryService.search("my-tenant", setOf("ds-1", "ds-2"), mockk())

        // then
        assertThat(result).all {
            prop(TimeSeriesQueryResult<*>::data).isEqualTo(emptyMap<String, Any>())
            prop(TimeSeriesQueryResult<*>::appliedWindow).isNull()
        }
        coVerifyOnce { dataSeriesRepository.findAllByTenantAndReferences("my-tenant", setOf("ds-1", "ds-2")) }
        confirmVerified(dataSeriesRepository, campaignRepository, timeSeriesDataProvider)
    }

    @Test
    internal fun `should not retrieve when there are data series with prepared query but no campaign`() =
        testDataProvider.runTest {
            // given
            coEvery {
                dataSeriesRepository.findAllByTenantAndReferences(
                    "my-tenant",
                    setOf("ds-1", "ds-2")
                )
            } returns listOf(
                mockk { every { query } returns "my-query" }
            )
            coEvery {
                campaignRepository.findInstantsAndDuration(
                    "my-tenant",
                    setOf("camp-1", "camp-2")
                )
            } returns CampaignsInstantsAndDuration(null, null, null)

            // when
            val result = timeSeriesDataQueryService.search("my-tenant", setOf("ds-1", "ds-2"), mockk {
                every { campaignsReferences } returns setOf("camp-1", "camp-2")
            })

            // then
            assertThat(result).all {
                prop(TimeSeriesQueryResult<*>::data).isEqualTo(emptyMap<String, Any>())
                prop(TimeSeriesQueryResult<*>::appliedWindow).isNull()
            }
            coVerifyOrder {
                dataSeriesRepository.findAllByTenantAndReferences("my-tenant", setOf("ds-1", "ds-2"))
                campaignRepository.findInstantsAndDuration("my-tenant", setOf("camp-1", "camp-2"))
            }
            confirmVerified(dataSeriesRepository, campaignRepository, timeSeriesDataProvider)
        }

    @Test
    internal fun `should sanitize the context and retrieve data when data series and campaigns are found`() =
        testDataProvider.runTest {
            // given
            coEvery {
                dataSeriesRepository.findAllByTenantAndReferences(
                    "my-tenant",
                    setOf("ds-1", "ds-2")
                )
            } returns listOf(
                mockk {
                    every { reference } returns "ref-1"
                    every { query } returns "my-query-1"
                },
                mockk {
                    every { reference } returns "ref-2"
                    every { query } returns "my-query-2"
                }
            )
            val campaignsInstantsAndDuration = CampaignsInstantsAndDuration(
                minStart = Instant.now() - Duration.ofMinutes(3), maxEnd = Instant.now(), maxDurationSec = 6_000
            )
            coEvery {
                campaignRepository.findInstantsAndDuration(
                    "my-tenant",
                    setOf("camp-1", "camp-2")
                )
            } returns campaignsInstantsAndDuration
            val retrievalResult = mockk<Map<String, Page<TimeSeriesRecord>>>()
            coEvery { timeSeriesDataProvider.retrieveRecords(any(), any()) } returns retrievalResult
            val providedRequest = mockk<DataRetrievalQueryExecutionRequest> {
                every { campaignsReferences } returns setOf("camp-1", "camp-2")
            }
            val appliedFrom = Instant.now() - Duration.ofMinutes(2)
            val appliedUntil = Instant.now() - Duration.ofMinutes(1)
            val sanitizedRetrievalContext = mockk<DataRetrievalQueryExecutionContext> {
                every { from } returns appliedFrom
                every { until } returns appliedUntil
                every { aggregationTimeframe } returns Duration.ofSeconds(30)
            }
            coEvery {
                timeSeriesDataQueryService["sanitizeRetrievalRequest"](
                    refEq(providedRequest),
                    refEq(campaignsInstantsAndDuration)
                )
            } returns sanitizedRetrievalContext

            // when
            val result = timeSeriesDataQueryService.search("my-tenant", setOf("ds-1", "ds-2"), providedRequest)

            // then
            assertThat(result).all {
                prop(TimeSeriesQueryResult<*>::data).isSameInstanceAs(retrievalResult)
                prop(TimeSeriesQueryResult<*>::appliedWindow).isEqualTo(
                    AppliedTimeWindow(appliedFrom, appliedUntil, Duration.ofSeconds(30))
                )
            }
            coVerifyOrder {
                dataSeriesRepository.findAllByTenantAndReferences("my-tenant", setOf("ds-1", "ds-2"))
                campaignRepository.findInstantsAndDuration("my-tenant", setOf("camp-1", "camp-2"))
                timeSeriesDataQueryService["sanitizeRetrievalRequest"](
                    refEq(providedRequest),
                    refEq(campaignsInstantsAndDuration)
                )
                timeSeriesDataProvider.retrieveRecords(
                    mapOf("ref-1" to "my-query-1", "ref-2" to "my-query-2"),
                    refEq(sanitizedRetrievalContext)
                )
            }
            confirmVerified(dataSeriesRepository, campaignRepository, timeSeriesDataProvider)
        }

    @Test
    internal fun `should replace the start of retrieval context when too early`() {
        // given
        val start = Instant.now() - Duration.ofMinutes(2)
        val end = Instant.now()
        val timeFrame = Duration.ofSeconds(1)
        val request = DataRetrievalQueryExecutionRequest(
            tenant = "my-tenant",
            campaignsReferences = setOf("camp-1", "camp-2"),
            scenariosNames = setOf("scen-1", "scen-2"),
            zones = setOf("zone-1", "zone-2"),
            from = start,
            until = end,
            aggregationTimeframe = timeFrame,
            page = 8,
            size = 165
        )
        val campaignsInstantsAndDuration = CampaignsInstantsAndDuration(
            minStart = start.plusMillis(1), maxEnd = end.plusMillis(1), maxDurationSec = 120
        )

        // when
        val result = timeSeriesDataQueryService.sanitizeRetrievalRequest(request, campaignsInstantsAndDuration)

        // then
        assertThat(result).all {
            prop(DataRetrievalQueryExecutionContext::tenant).isEqualTo("my-tenant")
            prop(DataRetrievalQueryExecutionContext::campaignsReferences).containsExactlyInAnyOrder("camp-1", "camp-2")
            prop(DataRetrievalQueryExecutionContext::scenariosNames).containsExactlyInAnyOrder("scen-1", "scen-2")
            prop(DataRetrievalQueryExecutionContext::zones).containsExactlyInAnyOrder("zone-1", "zone-2")
            prop(DataRetrievalQueryExecutionContext::from).isEqualTo(start.plusMillis(1))
            prop(DataRetrievalQueryExecutionContext::until).isEqualTo(end)
            prop(DataRetrievalQueryExecutionContext::aggregationTimeframe).isEqualTo(timeFrame)
            prop(DataRetrievalQueryExecutionContext::page).isEqualTo(8)
            prop(DataRetrievalQueryExecutionContext::size).isEqualTo(165)
        }
    }

    @Test
    internal fun `should replace the end of retrieval context when too late`() {
        // given
        val start = Instant.now() - Duration.ofMinutes(2)
        val end = Instant.now()
        val timeFrame = Duration.ofSeconds(1)
        val request = DataRetrievalQueryExecutionRequest(
            tenant = "my-tenant",
            campaignsReferences = setOf("camp-1", "camp-2"),
            scenariosNames = setOf("scen-1", "scen-2"),
            zones = setOf("zone-1", "zone-2"),
            from = start,
            until = end,
            aggregationTimeframe = timeFrame,
            page = 8,
            size = 165
        )
        val campaignsInstantsAndDuration = CampaignsInstantsAndDuration(
            minStart = start.minusMillis(1), maxEnd = end.minusMillis(1), maxDurationSec = 120
        )

        // when
        val result = timeSeriesDataQueryService.sanitizeRetrievalRequest(request, campaignsInstantsAndDuration)

        // then
        assertThat(result).all {
            prop(DataRetrievalQueryExecutionContext::tenant).isEqualTo("my-tenant")
            prop(DataRetrievalQueryExecutionContext::campaignsReferences).containsExactlyInAnyOrder("camp-1", "camp-2")
            prop(DataRetrievalQueryExecutionContext::scenariosNames).containsExactlyInAnyOrder("scen-1", "scen-2")
            prop(DataRetrievalQueryExecutionContext::zones).containsExactlyInAnyOrder("zone-1", "zone-2")
            prop(DataRetrievalQueryExecutionContext::from).isEqualTo(start)
            prop(DataRetrievalQueryExecutionContext::until).isEqualTo(end.minusMillis(1))
            prop(DataRetrievalQueryExecutionContext::aggregationTimeframe).isEqualTo(timeFrame)
            prop(DataRetrievalQueryExecutionContext::page).isEqualTo(8)
            prop(DataRetrievalQueryExecutionContext::size).isEqualTo(165)
        }
    }

    @Test
    internal fun `should replace the timeframe of retrieval context when too low`() {
        // given
        val start = Instant.now() - Duration.ofMinutes(2)
        val end = Instant.now()
        val timeFrame = Duration.ofMillis(1)
        val request = DataRetrievalQueryExecutionRequest(
            tenant = "my-tenant",
            campaignsReferences = setOf("camp-1", "camp-2"),
            scenariosNames = setOf("scen-1", "scen-2"),
            zones = setOf("zone-1", "zone-2"),
            from = start,
            until = end,
            aggregationTimeframe = timeFrame,
            page = 8,
            size = 165
        )
        val campaignsInstantsAndDuration = CampaignsInstantsAndDuration(
            minStart = start.minusMillis(1), maxEnd = end.plusMillis(1), maxDurationSec = 120
        )

        // when
        val result = timeSeriesDataQueryService.sanitizeRetrievalRequest(request, campaignsInstantsAndDuration)

        // then
        assertThat(result).all {
            prop(DataRetrievalQueryExecutionContext::tenant).isEqualTo("my-tenant")
            prop(DataRetrievalQueryExecutionContext::campaignsReferences).containsExactlyInAnyOrder("camp-1", "camp-2")
            prop(DataRetrievalQueryExecutionContext::scenariosNames).containsExactlyInAnyOrder("scen-1", "scen-2")
            prop(DataRetrievalQueryExecutionContext::zones).containsExactlyInAnyOrder("zone-1", "zone-2")
            prop(DataRetrievalQueryExecutionContext::from).isEqualTo(start)
            prop(DataRetrievalQueryExecutionContext::until).isEqualTo(end)
            prop(DataRetrievalQueryExecutionContext::aggregationTimeframe).isEqualTo(Duration.ofSeconds(1))
            prop(DataRetrievalQueryExecutionContext::page).isEqualTo(8)
            prop(DataRetrievalQueryExecutionContext::size).isEqualTo(165)
        }
    }

    @Test
    internal fun `should set values of the retrieval context when missing`() {
        // given
        val start = Instant.now() - Duration.ofMinutes(2)
        val end = Instant.now()
        val request = DataRetrievalQueryExecutionRequest(
            tenant = "my-tenant",
            campaignsReferences = setOf("camp-1", "camp-2"),
            scenariosNames = setOf("scen-1", "scen-2"),
            zones = setOf("zone-1", "zone-2"),
            from = start,
            until = end,
            aggregationTimeframe = null,
            page = 8,
            size = 165
        )
        val campaignsInstantsAndDuration = CampaignsInstantsAndDuration(
            minStart = start.minusMillis(1), maxEnd = end.plusMillis(1), maxDurationSec = 120
        )

        // when
        val result = timeSeriesDataQueryService.sanitizeRetrievalRequest(request, campaignsInstantsAndDuration)

        // then
        assertThat(result).all {
            prop(DataRetrievalQueryExecutionContext::tenant).isEqualTo("my-tenant")
            prop(DataRetrievalQueryExecutionContext::campaignsReferences).containsExactlyInAnyOrder("camp-1", "camp-2")
            prop(DataRetrievalQueryExecutionContext::scenariosNames).containsExactlyInAnyOrder("scen-1", "scen-2")
            prop(DataRetrievalQueryExecutionContext::zones).containsExactlyInAnyOrder("zone-1", "zone-2")
            prop(DataRetrievalQueryExecutionContext::from).isEqualTo(start)
            prop(DataRetrievalQueryExecutionContext::until).isEqualTo(end)
            prop(DataRetrievalQueryExecutionContext::aggregationTimeframe).isEqualTo(Duration.ofSeconds(1))
            prop(DataRetrievalQueryExecutionContext::page).isEqualTo(8)
            prop(DataRetrievalQueryExecutionContext::size).isEqualTo(165)
        }
    }

    @Test
    internal fun `should keep the retrieval context when values are within the limits`() {
        // given
        val start = Instant.now() - Duration.ofMinutes(2)
        val end = Instant.now()
        val timeFrame = Duration.ofSeconds(1)
        val request = DataRetrievalQueryExecutionRequest(
            tenant = "my-tenant",
            campaignsReferences = setOf("camp-1", "camp-2"),
            scenariosNames = setOf("scen-1", "scen-2"),
            zones = setOf("zone-1", "zone-2"),
            from = start,
            until = end,
            aggregationTimeframe = timeFrame,
            page = 8,
            size = 165
        )
        val campaignsInstantsAndDuration = CampaignsInstantsAndDuration(
            minStart = start.minusMillis(1), maxEnd = end.plusMillis(1), maxDurationSec = 120
        )

        // when
        val result = timeSeriesDataQueryService.sanitizeRetrievalRequest(request, campaignsInstantsAndDuration)

        // then
        assertThat(result).all {
            prop(DataRetrievalQueryExecutionContext::tenant).isEqualTo("my-tenant")
            prop(DataRetrievalQueryExecutionContext::campaignsReferences).containsExactlyInAnyOrder("camp-1", "camp-2")
            prop(DataRetrievalQueryExecutionContext::scenariosNames).containsExactlyInAnyOrder("scen-1", "scen-2")
            prop(DataRetrievalQueryExecutionContext::zones).containsExactlyInAnyOrder("zone-1", "zone-2")
            prop(DataRetrievalQueryExecutionContext::from).isEqualTo(start)
            prop(DataRetrievalQueryExecutionContext::until).isEqualTo(end)
            prop(DataRetrievalQueryExecutionContext::aggregationTimeframe).isEqualTo(timeFrame)
            prop(DataRetrievalQueryExecutionContext::page).isEqualTo(8)
            prop(DataRetrievalQueryExecutionContext::size).isEqualTo(165)
        }
    }

    @ParameterizedTest(name = "should normalize the sort direction: ${ParameterizedTest.ARGUMENTS_PLACEHOLDER}")
    @CsvSource("asc,ASC", "Asc,ASC", "DESC,DESC", "desc,DESC")
    internal fun `given a valid sort direction when sanitizing the retrieval request then the normalized direction is kept`(
        requestedSort: String,
        expectedSort: String
    ) {
        // given
        val request = retrievalRequest(sort = requestedSort)

        // when
        val result = timeSeriesDataQueryService.sanitizeRetrievalRequest(request, campaignsInstantsAndDurationFor(request))

        // then
        assertThat(result).prop(DataRetrievalQueryExecutionContext::sort).isEqualTo(expectedSort)
    }

    @Test
    internal fun `given no sort direction when sanitizing the retrieval request then the provider default is kept`() {
        // given
        val request = retrievalRequest(sort = null)

        // when
        val result = timeSeriesDataQueryService.sanitizeRetrievalRequest(request, campaignsInstantsAndDurationFor(request))

        // then
        assertThat(result).prop(DataRetrievalQueryExecutionContext::sort).isNull()
    }

    @Test
    internal fun `given an unsupported sort direction when sanitizing the retrieval request then it is refused`() {
        // given
        val request = retrievalRequest(sort = "timestamp; DROP TABLE meters")

        // when + then
        assertThrows<IllegalArgumentException> {
            timeSeriesDataQueryService.sanitizeRetrievalRequest(request, campaignsInstantsAndDurationFor(request))
        }
    }

    private fun retrievalRequest(sort: String?) = DataRetrievalQueryExecutionRequest(
        tenant = "my-tenant",
        campaignsReferences = setOf("camp-1"),
        from = Instant.now() - Duration.ofMinutes(2),
        until = Instant.now(),
        sort = sort
    )

    private fun campaignsInstantsAndDurationFor(request: DataRetrievalQueryExecutionRequest) =
        CampaignsInstantsAndDuration(minStart = request.from, maxEnd = request.until, maxDurationSec = 120)

    @ParameterizedTest(name = "should calculate the minimal aggregation stage: ${ParameterizedTest.ARGUMENTS_PLACEHOLDER}")
    @CsvSource(
        "PT0.5S,PT1S",
        "PT400S,PT1S",
        "PT401S,PT5S",
        "PT2000S,PT5S",
        "PT2001S,PT10S",
        "PT4000S,PT10S",
        "PT4001S,PT30S",
        "PT200M,PT30S",
        "PT201M,PT1M",
        "PT400M,PT1M",
        "PT400M1S,PT5M",
        "PT2000M,PT5M",
        "PT2000M1S,PT10M",
        "PT4000M,PT10M",
        "PT4000M1S,PT30M",
        "PT200H,PT30M",
        "PT200H1M,PT1H",
        "PT400H,PT1H",
        "PT400H1S,PT2H",
        "PT800H,PT2H",
        "PT800H1S,PT4H",
        "PT1600H,PT4H",
        "PT1600H1S,PT6H",
        "P100D,PT6H",
        "P100DT1S,PT12H",
        "P200D,PT12H",
        "P200DT1S,P1D",
        "P400D,P1D",
        "P400DT1S,P2D",
        "P800D,P2D",
        "P800DT1S,P7D",
        "P40000D,P7D"
    )
    internal fun `should calculate the minimal aggregation stage`(
        maxCampaignDuration: Duration,
        expectedTimeframe: Duration
    ) {
        assertThat(timeSeriesDataQueryService.calculateMinimumAggregationTimeframe(maxCampaignDuration)).isEqualTo(
            expectedTimeframe
        )
    }
}