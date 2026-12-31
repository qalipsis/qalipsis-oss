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
import assertk.assertions.containsExactly
import assertk.assertions.containsOnly
import assertk.assertions.hasSize
import assertk.assertions.isDataClassEqualTo
import assertk.assertions.isEqualTo
import assertk.assertions.isNull
import assertk.assertions.prop
import io.micronaut.data.model.Page
import io.micronaut.data.model.Pageable
import io.micronaut.data.model.Sort
import io.micronaut.http.HttpStatus
import io.micronaut.http.exceptions.HttpStatusException
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.coVerifyOrder
import io.mockk.confirmVerified
import io.mockk.every
import io.mockk.excludeRecords
import io.mockk.impl.annotations.InjectMockKs
import io.mockk.impl.annotations.MockK
import io.mockk.mockk
import io.qalipsis.api.lang.IdGenerator
import io.qalipsis.api.query.QueryAggregationOperator
import io.qalipsis.api.query.QueryClause
import io.qalipsis.api.query.QueryClauseOperator
import io.qalipsis.api.query.QueryDescription
import io.qalipsis.api.report.DataField
import io.qalipsis.api.report.DataFieldType
import io.qalipsis.core.head.jdbc.entity.DataSeriesEntity
import io.qalipsis.core.head.jdbc.entity.DataSeriesFilterEntity
import io.qalipsis.core.head.jdbc.repository.DataSeriesRepository
import io.qalipsis.core.head.model.DataSeries
import io.qalipsis.core.head.model.DataSeriesCreationRequest
import io.qalipsis.core.head.model.DataSeriesFilter
import io.qalipsis.core.head.model.DataSeriesPatch
import io.qalipsis.core.head.security.TenantProvider
import io.qalipsis.core.head.security.UserProvider
import io.qalipsis.test.coroutines.TestDispatcherProvider
import io.qalipsis.test.mockk.WithMockk
import io.qalipsis.test.mockk.coVerifyNever
import io.qalipsis.test.mockk.coVerifyOnce
import io.qalipsis.test.mockk.relaxedMockk
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.flowOf
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.junit.jupiter.api.extension.RegisterExtension
import java.time.Duration
import java.time.Instant

@WithMockk
internal class DataSeriesServiceImplTest {

    @field:RegisterExtension
    val testDispatcherProvider = TestDispatcherProvider()

    @MockK
    private lateinit var dataSeriesRepository: DataSeriesRepository

    @MockK
    private lateinit var tenantProvider: TenantProvider

    @MockK
    private lateinit var userProvider: UserProvider

    @MockK
    private lateinit var idGenerator: IdGenerator

    @MockK
    private lateinit var dataProvider: DataProvider

    @MockK
    private lateinit var coroutineScope: CoroutineScope

    @InjectMockKs
    private lateinit var dataSeriesService: DataSeriesServiceImpl

    @Test
    internal fun `should create the data series with the default operation, no field name and color opacity of 5`() =
        testDispatcherProvider.runTest {
            // given
            coEvery {
                dataSeriesRepository.existsByTenantReferenceAndDisplayNameAndIdNot(
                    any(),
                    any(),
                    any()
                )
            } returns false
            coEvery { dataSeriesRepository.save(any()) } returnsArgument 0
            coEvery { tenantProvider.findIdByReference("my-tenant") } returns 123L
            coEvery { userProvider.findIdByUsername("my-user") } returns 456L
            coEvery { idGenerator.short() } returns "the-reference"
            coEvery { dataProvider.createQuery("my-tenant", DataType.EVENTS, any()) } returns "the-query"
            coEvery { dataProvider.listFields("my-tenant", DataType.EVENTS, "my-event") } returns EVENT_FIELDS

            val dataSeries = DataSeriesCreationRequest(
                displayName = "the-name",
                dataType = DataType.EVENTS,
                valueName = "my-event",
                color = "#ff761c",
                filters = setOf(DataSeriesFilter("field-1", QueryClauseOperator.IS_IN, "A,B")),
                fieldName = null,
                aggregationOperation = null,
                timeframeUnit = Duration.ofSeconds(2),
                displayFormat = "#0.000",
                colorOpacity = 5
            )

            // when
            val result = dataSeriesService.create(creator = "my-user", tenant = "my-tenant", dataSeries = dataSeries)

            // then
            assertThat(result).all {
                prop(DataSeries::reference).isEqualTo("the-reference")
                prop(DataSeries::creator).isEqualTo("my-user")
                prop(DataSeries::displayName).isEqualTo("the-name")
                prop(DataSeries::sharingMode).isEqualTo(SharingMode.READONLY)
                prop(DataSeries::dataType).isEqualTo(DataType.EVENTS)
                prop(DataSeries::valueName).isEqualTo("my-event")
                prop(DataSeries::color).isEqualTo("#FF761C")
                prop(DataSeries::filters).isEqualTo(
                    setOf(
                        DataSeriesFilter(
                            "field-1",
                            QueryClauseOperator.IS_IN,
                            "A,B"
                        )
                    )
                )
                prop(DataSeries::fieldName).isNull()
                prop(DataSeries::aggregationOperation).isEqualTo(QueryAggregationOperator.COUNT)
                prop(DataSeries::timeframeUnit).isEqualTo(Duration.ofSeconds(2))
                prop(DataSeries::displayFormat).isEqualTo("#0.000")
                prop(DataSeries::colorOpacity).isEqualTo(5)
            }
            coVerify {
                dataSeriesRepository.existsByTenantReferenceAndDisplayNameAndIdNot("my-tenant", "the-name", -1)
                dataProvider.createQuery("my-tenant", DataType.EVENTS, withArg {
                    assertThat(it).isDataClassEqualTo(
                        QueryDescription(
                            filters = listOf(
                                QueryClause("tag.field-1", QueryClauseOperator.IS_IN, "A,B"),
                                QueryClause("name", QueryClauseOperator.IS, "my-event")
                            ),
                            fieldName = null,
                            aggregationOperation = QueryAggregationOperator.COUNT,
                            timeframeUnit = Duration.ofSeconds(2)
                        )
                    )
                })
                dataSeriesRepository.save(withArg {
                    assertThat(it).all {
                        prop(DataSeriesEntity::id).isEqualTo(-1)
                        prop(DataSeriesEntity::reference).isEqualTo("the-reference")
                        prop(DataSeriesEntity::tenantId).isEqualTo(123L)
                        prop(DataSeriesEntity::creatorId).isEqualTo(456L)
                        prop(DataSeriesEntity::displayName).isEqualTo("the-name")
                        prop(DataSeriesEntity::sharingMode).isEqualTo(SharingMode.READONLY)
                        prop(DataSeriesEntity::dataType).isEqualTo(DataType.EVENTS)
                        prop(DataSeriesEntity::color).isEqualTo("#FF761C")
                        prop(DataSeriesEntity::filters).containsOnly(
                            DataSeriesFilterEntity(
                                "field-1",
                                QueryClauseOperator.IS_IN,
                                "A,B"
                            )
                        )
                        prop(DataSeriesEntity::fieldName).isNull()
                        prop(DataSeriesEntity::aggregationOperation).isEqualTo(QueryAggregationOperator.COUNT)
                        prop(DataSeriesEntity::timeframeUnitMs).isEqualTo(2_000L)
                        prop(DataSeriesEntity::displayFormat).isEqualTo("#0.000")
                        prop(DataSeriesEntity::query).isEqualTo("the-query")
                        prop(DataSeriesEntity::colorOpacity).isEqualTo(5)
                    }
                })
            }
        }

    @Test
    internal fun `should create the data series with the specified operation and field name`() =
        testDispatcherProvider.runTest {
            // given
            coEvery {
                dataSeriesRepository.existsByTenantReferenceAndDisplayNameAndIdNot(
                    any(),
                    any(),
                    any()
                )
            } returns false
            coEvery { dataSeriesRepository.save(any()) } returnsArgument 0
            coEvery { tenantProvider.findIdByReference("my-tenant") } returns 123L
            coEvery { userProvider.findIdByUsername("my-user") } returns 456L
            coEvery { idGenerator.short() } returns "the-reference"
            coEvery { dataProvider.createQuery("my-tenant", DataType.EVENTS, any()) } returns "the-query"
            coEvery { dataProvider.listFields("my-tenant", DataType.EVENTS, "my-event") } returns EVENT_FIELDS
            val dataSeries = DataSeriesCreationRequest(
                displayName = "the-name",
                sharingMode = SharingMode.WRITE,
                dataType = DataType.EVENTS,
                valueName = "my-event",
                color = "#ff761c",
                filters = setOf(DataSeriesFilter("field-1", QueryClauseOperator.IS_IN, "A,B")),
                fieldName = "the field",
                aggregationOperation = QueryAggregationOperator.AVERAGE,
                timeframeUnit = Duration.ofSeconds(2),
                displayFormat = "#0.000"
            )

            // when
            val result = dataSeriesService.create(creator = "my-user", tenant = "my-tenant", dataSeries = dataSeries)

            // then
            assertThat(result).all {
                prop(DataSeries::reference).isEqualTo("the-reference")
                prop(DataSeries::creator).isEqualTo("my-user")
                prop(DataSeries::displayName).isEqualTo("the-name")
                prop(DataSeries::sharingMode).isEqualTo(SharingMode.WRITE)
                prop(DataSeries::dataType).isEqualTo(DataType.EVENTS)
                prop(DataSeries::valueName).isEqualTo("my-event")
                prop(DataSeries::valueName).isEqualTo("my-event")
                prop(DataSeries::color).isEqualTo("#FF761C")
                prop(DataSeries::filters).isEqualTo(
                    setOf(
                        DataSeriesFilter(
                            "field-1",
                            QueryClauseOperator.IS_IN,
                            "A,B"
                        )
                    )
                )
                prop(DataSeries::fieldName).isEqualTo("the field")
                prop(DataSeries::aggregationOperation).isEqualTo(QueryAggregationOperator.AVERAGE)
                prop(DataSeries::timeframeUnit).isEqualTo(Duration.ofSeconds(2))
                prop(DataSeries::displayFormat).isEqualTo("#0.000")
                prop(DataSeries::colorOpacity).isNull()
            }
            coVerify {
                dataSeriesRepository.existsByTenantReferenceAndDisplayNameAndIdNot("my-tenant", "the-name", -1)
                dataProvider.createQuery("my-tenant", DataType.EVENTS, withArg {
                    assertThat(it).isDataClassEqualTo(
                        QueryDescription(
                            filters = listOf(
                                QueryClause("tag.field-1", QueryClauseOperator.IS_IN, "A,B"),
                                QueryClause("name", QueryClauseOperator.IS, "my-event")
                            ),
                            fieldName = "the field",
                            aggregationOperation = QueryAggregationOperator.AVERAGE,
                            timeframeUnit = Duration.ofSeconds(2)
                        )
                    )
                })
                dataSeriesRepository.save(withArg {
                    assertThat(it).all {
                        prop(DataSeriesEntity::id).isEqualTo(-1)
                        prop(DataSeriesEntity::reference).isEqualTo("the-reference")
                        prop(DataSeriesEntity::tenantId).isEqualTo(123L)
                        prop(DataSeriesEntity::creatorId).isEqualTo(456L)
                        prop(DataSeriesEntity::displayName).isEqualTo("the-name")
                        prop(DataSeriesEntity::sharingMode).isEqualTo(SharingMode.WRITE)
                        prop(DataSeriesEntity::dataType).isEqualTo(DataType.EVENTS)
                        prop(DataSeriesEntity::valueName).isEqualTo("my-event")
                        prop(DataSeriesEntity::color).isEqualTo("#FF761C")
                        prop(DataSeriesEntity::filters).containsOnly(
                            DataSeriesFilterEntity(
                                "field-1",
                                QueryClauseOperator.IS_IN,
                                "A,B"
                            )
                        )
                        prop(DataSeriesEntity::fieldName).isEqualTo("the field")
                        prop(DataSeriesEntity::aggregationOperation).isEqualTo(QueryAggregationOperator.AVERAGE)
                        prop(DataSeriesEntity::timeframeUnitMs).isEqualTo(2_000L)
                        prop(DataSeriesEntity::displayFormat).isEqualTo("#0.000")
                        prop(DataSeriesEntity::query).isEqualTo("the-query")
                        prop(DataSeriesEntity::colorOpacity).isNull()
                    }
                })
            }
        }

    @Test
    internal fun `given filters on fields and tags when creating a data series then fields are kept and tags are prefixed once`() =
        testDispatcherProvider.runTest {
            // given
            coEvery { dataSeriesRepository.existsByTenantReferenceAndDisplayNameAndIdNot(any(), any(), any()) } returns false
            coEvery { dataSeriesRepository.save(any()) } returnsArgument 0
            coEvery { tenantProvider.findIdByReference("my-tenant") } returns 123L
            coEvery { userProvider.findIdByUsername("my-user") } returns 456L
            coEvery { idGenerator.short() } returns "the-reference"
            coEvery { dataProvider.listFields("my-tenant", DataType.EVENTS, "my-event") } returns EVENT_FIELDS
            coEvery { dataProvider.createQuery("my-tenant", DataType.EVENTS, any()) } returns "the-query"
            val dataSeries = DataSeriesCreationRequest(
                displayName = "the-name",
                dataType = DataType.EVENTS,
                valueName = "my-event",
                color = null,
                filters = setOf(
                    DataSeriesFilter("number", QueryClauseOperator.IS_GREATER_THAN, "12"),
                    DataSeriesFilter("tag.step", QueryClauseOperator.IS, "the-step"),
                    DataSeriesFilter("tags.zone", QueryClauseOperator.IS, "the-zone"),
                    DataSeriesFilter("status", QueryClauseOperator.IS_NOT, "ok")
                ),
                fieldName = null,
                aggregationOperation = null,
                timeframeUnit = null,
                displayFormat = null
            )

            // when
            dataSeriesService.create(creator = "my-user", tenant = "my-tenant", dataSeries = dataSeries)

            // then
            coVerifyOrder {
                dataProvider.listFields("my-tenant", DataType.EVENTS, "my-event")
                dataProvider.createQuery("my-tenant", DataType.EVENTS, withArg {
                    assertThat(it.filters.toList()).containsExactly(
                        QueryClause("number", QueryClauseOperator.IS_GREATER_THAN, "12"),
                        QueryClause("tag.step", QueryClauseOperator.IS, "the-step"),
                        QueryClause("tags.zone", QueryClauseOperator.IS, "the-zone"),
                        QueryClause("tag.status", QueryClauseOperator.IS_NOT, "ok"),
                        QueryClause("name", QueryClauseOperator.IS, "my-event")
                    )
                })
            }
        }

    @Test
    internal fun `given no filter when creating a data series then the fields are not listed`() =
        testDispatcherProvider.runTest {
            // given
            coEvery { dataSeriesRepository.existsByTenantReferenceAndDisplayNameAndIdNot(any(), any(), any()) } returns false
            coEvery { dataSeriesRepository.save(any()) } returnsArgument 0
            coEvery { tenantProvider.findIdByReference("my-tenant") } returns 123L
            coEvery { userProvider.findIdByUsername("my-user") } returns 456L
            coEvery { idGenerator.short() } returns "the-reference"
            coEvery { dataProvider.createQuery("my-tenant", DataType.METERS, any()) } returns "the-query"
            val dataSeries = DataSeriesCreationRequest(
                displayName = "the-name",
                dataType = DataType.METERS,
                valueName = "my-meter",
                color = null,
                filters = emptySet(),
                fieldName = "count",
                aggregationOperation = null,
                timeframeUnit = null,
                displayFormat = null
            )

            // when
            dataSeriesService.create(creator = "my-user", tenant = "my-tenant", dataSeries = dataSeries)

            // then
            coVerifyNever { dataProvider.listFields(any(), any(), any()) }
            coVerifyOnce {
                dataProvider.createQuery("my-tenant", DataType.METERS, withArg {
                    assertThat(it.filters.toList()).containsExactly(QueryClause("name", QueryClauseOperator.IS, "my-meter"))
                })
            }
        }

    @Test
    internal fun `should not create the data series with the specified operation requires a field name, which is missing`() =
        testDispatcherProvider.runTest {
            // given
            coEvery {
                dataSeriesRepository.existsByTenantReferenceAndDisplayNameAndIdNot(
                    any(),
                    any(),
                    any()
                )
            } returns false
            coEvery { dataSeriesRepository.save(any()) } returnsArgument 0
            coEvery { tenantProvider.findIdByReference("my-tenant") } returns 123L
            coEvery { userProvider.findIdByUsername("my-user") } returns 456L
            coEvery { idGenerator.short() } returns "the-reference"
            val dataSeries = DataSeriesCreationRequest(
                displayName = "the-name",
                dataType = DataType.EVENTS,
                valueName = "my-event",
                color = "#ff761c",
                filters = setOf(DataSeriesFilter("field-1", QueryClauseOperator.IS_IN, "A,B")),
                fieldName = null,
                aggregationOperation = QueryAggregationOperator.AVERAGE,
                timeframeUnit = Duration.ofSeconds(2),
                displayFormat = "#0.000"
            )

            // when
            assertThrows<IllegalArgumentException> {
                dataSeriesService.create(creator = "my-user", tenant = "my-tenant", dataSeries = dataSeries)
            }
        }

    @Test
    internal fun `should not create the data series with one with the same name exists in the tenant`() =
        testDispatcherProvider.runTest {
            // given
            coEvery {
                dataSeriesRepository.existsByTenantReferenceAndDisplayNameAndIdNot(
                    any(),
                    any(),
                    any()
                )
            } returns true
            val dataSeries = DataSeriesCreationRequest(
                displayName = "the-name",
                dataType = DataType.EVENTS,
                valueName = "my-event",
                color = "#ff761c",
                filters = setOf(DataSeriesFilter("field-1", QueryClauseOperator.IS_IN, "A,B")),
                fieldName = null,
                aggregationOperation = QueryAggregationOperator.AVERAGE,
                timeframeUnit = Duration.ofSeconds(2),
                displayFormat = "#0.000"
            )

            // when
            assertThrows<IllegalArgumentException> {
                dataSeriesService.create(creator = "my-user", tenant = "my-tenant", dataSeries = dataSeries)
            }
        }

    @Test
    internal fun `should get the data series when shared`() =
        testDispatcherProvider.runTest {
            // given
            coEvery {
                dataSeriesRepository.findByTenantAndReference(
                    "my-tenant",
                    "my-data-series"
                )
            } returns DataSeriesEntity(
                reference = "my-data-series",
                tenantId = -1,
                creatorId = 3912L,
                displayName = "the-name",
                dataType = DataType.EVENTS,
                valueName = "my-event",
                sharingMode = SharingMode.READONLY,
                color = "#FF761C",
                filters = setOf(DataSeriesFilterEntity("field-1", QueryClauseOperator.IS_IN, "A,B")),
                fieldName = "the field",
                aggregationOperation = QueryAggregationOperator.AVERAGE,
                timeframeUnitMs = 2_000,
                displayFormat = "#0.000",
                query = "the query"
            )
            coEvery { userProvider.findUsernameById(3912L) } returns "the-creator"

            // when
            val result = dataSeriesService.get(tenant = "my-tenant", username = "my-user", reference = "my-data-series")

            // then
            assertThat(result).all {
                prop(DataSeries::reference).isEqualTo("my-data-series")
                prop(DataSeries::creator).isEqualTo("the-creator")
                prop(DataSeries::displayName).isEqualTo("the-name")
                prop(DataSeries::sharingMode).isEqualTo(SharingMode.READONLY)
                prop(DataSeries::dataType).isEqualTo(DataType.EVENTS)
                prop(DataSeries::valueName).isEqualTo("my-event")
                prop(DataSeries::color).isEqualTo("#FF761C")
                prop(DataSeries::filters).isEqualTo(
                    setOf(
                        DataSeriesFilter(
                            "field-1",
                            QueryClauseOperator.IS_IN,
                            "A,B"
                        )
                    )
                )
                prop(DataSeries::fieldName).isEqualTo("the field")
                prop(DataSeries::aggregationOperation).isEqualTo(QueryAggregationOperator.AVERAGE)
                prop(DataSeries::timeframeUnit).isEqualTo(Duration.ofSeconds(2))
                prop(DataSeries::displayFormat).isEqualTo("#0.000")
                prop(DataSeries::colorOpacity).isNull()
            }
        }

    @Test
    internal fun `should get the data series when owned if not shared`() = testDispatcherProvider.runTest {
        // given
        coEvery {
            dataSeriesRepository.findByTenantAndReference(
                "my-tenant",
                "my-data-series"
            )
        } returns DataSeriesEntity(
            reference = "my-data-series",
            tenantId = -1,
            creatorId = 3912L,
            displayName = "the-name",
            dataType = DataType.EVENTS,
            valueName = "my-event",
            sharingMode = SharingMode.NONE,
            color = "#FF761C",
            filters = setOf(DataSeriesFilterEntity("field-1", QueryClauseOperator.IS_IN, "A,B")),
            fieldName = "the field",
            aggregationOperation = QueryAggregationOperator.AVERAGE,
            timeframeUnitMs = 2_000,
            displayFormat = "#0.000",
            query = "the query"
        )
        coEvery { userProvider.findUsernameById(3912L) } returns "the-creator"

        // when
        val result = dataSeriesService.get(tenant = "my-tenant", username = "the-creator", reference = "my-data-series")

        // then
        assertThat(result).all {
            prop(DataSeries::reference).isEqualTo("my-data-series")
            prop(DataSeries::creator).isEqualTo("the-creator")
            prop(DataSeries::displayName).isEqualTo("the-name")
            prop(DataSeries::sharingMode).isEqualTo(SharingMode.NONE)
            prop(DataSeries::dataType).isEqualTo(DataType.EVENTS)
            prop(DataSeries::valueName).isEqualTo("my-event")
            prop(DataSeries::color).isEqualTo("#FF761C")
            prop(DataSeries::filters).isEqualTo(setOf(DataSeriesFilter("field-1", QueryClauseOperator.IS_IN, "A,B")))
            prop(DataSeries::fieldName).isEqualTo("the field")
            prop(DataSeries::aggregationOperation).isEqualTo(QueryAggregationOperator.AVERAGE)
            prop(DataSeries::timeframeUnit).isEqualTo(Duration.ofSeconds(2))
            prop(DataSeries::displayFormat).isEqualTo("#0.000")
            prop(DataSeries::colorOpacity).isNull()
        }
    }

    @Test
    internal fun `should not get the data series when not shared`() = testDispatcherProvider.runTest {
        // given
        coEvery {
            dataSeriesRepository.findByTenantAndReference(
                "my-tenant",
                "my-data-series"
            )
        } returns DataSeriesEntity(
            reference = "my-data-series",
            tenantId = -1,
            creatorId = 3912L,
            displayName = "the-name",
            dataType = DataType.EVENTS,
            valueName = "my-event",
            sharingMode = SharingMode.NONE,
            color = "#FF761C",
            filters = setOf(DataSeriesFilterEntity("field-1", QueryClauseOperator.IS_IN, "A,B")),
            fieldName = "the field",
            aggregationOperation = QueryAggregationOperator.AVERAGE,
            timeframeUnitMs = 2_000,
            displayFormat = "#0.000",
            query = "the query"
        )
        coEvery { userProvider.findUsernameById(3912L) } returns "the-creator"

        // when
        val exception = assertThrows<HttpStatusException> {
            dataSeriesService.get(tenant = "my-tenant", username = "the-user", reference = "my-data-series")
        }

        // then
        assertThat(exception.status).isEqualTo(HttpStatus.FORBIDDEN)
    }

    @Test
    internal fun `should update the data series when shared in write and save if there are changes`() =
        testDispatcherProvider.runTest {
            // given
            coEvery {
                dataSeriesRepository.existsByTenantReferenceAndDisplayNameAndIdNot(
                    any(),
                    any(),
                    any()
                )
            } returns false
            coEvery { dataProvider.createQuery("my-tenant", DataType.EVENTS, any()) } returns "the new query"
            coEvery { dataProvider.listFields("my-tenant", DataType.EVENTS, "my-event") } returns EVENT_FIELDS
            coEvery { dataSeriesRepository.update(any()) } returnsArgument 0
            val entity = DataSeriesEntity(
                id = 6432,
                version = Instant.now(),
                reference = "my-data-series",
                tenantId = -1,
                creatorId = 3912L,
                displayName = "the-name",
                dataType = DataType.EVENTS,
                valueName = "my-event",
                sharingMode = SharingMode.WRITE,
                color = "#FF761C",
                filters = setOf(DataSeriesFilterEntity("field-1", QueryClauseOperator.IS_IN, "A,B")),
                fieldName = "the field",
                aggregationOperation = QueryAggregationOperator.AVERAGE,
                timeframeUnitMs = 2_000,
                displayFormat = "#0.000",
                query = "the query"
            )
            coEvery {
                dataSeriesRepository.findByTenantAndReference(
                    "my-tenant",
                    "my-data-series"
                )
            } returns entity
            coEvery { userProvider.findUsernameById(3912L) } returns "the-creator"
            val patch1 = mockk<DataSeriesPatch> { every { apply(any<DataSeriesEntity>()) } returns true }
            val patch2 = mockk<DataSeriesPatch> { every { apply(any<DataSeriesEntity>()) } returns false }

            // when
            val result = dataSeriesService.update(
                tenant = "my-tenant",
                username = "my-user",
                reference = "my-data-series",
                listOf(patch1, patch2)
            )

            // then
            assertThat(result).all {
                prop(DataSeries::reference).isEqualTo("my-data-series")
                prop(DataSeries::creator).isEqualTo("the-creator")
                prop(DataSeries::displayName).isEqualTo("the-name")
                prop(DataSeries::sharingMode).isEqualTo(SharingMode.WRITE)
                prop(DataSeries::dataType).isEqualTo(DataType.EVENTS)
                prop(DataSeries::valueName).isEqualTo("my-event")
                prop(DataSeries::color).isEqualTo("#FF761C")
                prop(DataSeries::filters).isEqualTo(
                    setOf(DataSeriesFilter("field-1", QueryClauseOperator.IS_IN, "A,B"))
                )
                prop(DataSeries::fieldName).isEqualTo("the field")
                prop(DataSeries::aggregationOperation).isEqualTo(QueryAggregationOperator.AVERAGE)
                prop(DataSeries::timeframeUnit).isEqualTo(Duration.ofSeconds(2))
                prop(DataSeries::displayFormat).isEqualTo("#0.000")
                prop(DataSeries::colorOpacity).isNull()
            }
            assertThat(entity.query).isEqualTo("the new query")
            coVerifyOrder {
                dataSeriesRepository.findByTenantAndReference(tenant = "my-tenant", reference = "my-data-series")
                userProvider.findUsernameById(3912L)
                patch1.apply(refEq(entity))
                patch2.apply(refEq(entity))
                dataProvider.createQuery("my-tenant", DataType.EVENTS, withArg {
                    assertThat(it).isDataClassEqualTo(
                        QueryDescription(
                            filters = listOf(
                                QueryClause("tag.field-1", QueryClauseOperator.IS_IN, "A,B"),
                                QueryClause("name", QueryClauseOperator.IS, "my-event")
                            ),
                            fieldName = "the field",
                            aggregationOperation = QueryAggregationOperator.AVERAGE,
                            timeframeUnit = Duration.ofSeconds(2)
                        )
                    )
                })
                dataSeriesRepository.existsByTenantReferenceAndDisplayNameAndIdNot("my-tenant", "the-name", 6432)
                dataSeriesRepository.update(refEq(entity))
            }
        }

    @Test
    internal fun `should update the data series when shared in write but not save if there is no change`() =
        testDispatcherProvider.runTest {
            // given
            val entity = DataSeriesEntity(
                id = 6432,
                version = Instant.now(),
                reference = "my-data-series",
                tenantId = -1,
                creatorId = 3912L,
                displayName = "the-name",
                dataType = DataType.EVENTS,
                valueName = "my-event",
                sharingMode = SharingMode.WRITE,
                color = "#FF761C",
                filters = setOf(DataSeriesFilterEntity("field-1", QueryClauseOperator.IS_IN, "A,B")),
                fieldName = "the field",
                aggregationOperation = QueryAggregationOperator.AVERAGE,
                timeframeUnitMs = 2_000,
                displayFormat = "#0.000",
                query = "the query"
            )
            coEvery {
                dataSeriesRepository.findByTenantAndReference(
                    "my-tenant",
                    "my-data-series"
                )
            } returns entity
            coEvery { userProvider.findUsernameById(3912L) } returns "the-creator"
            val patch1 = mockk<DataSeriesPatch> { every { apply(any<DataSeriesEntity>()) } returns false }
            val patch2 = mockk<DataSeriesPatch> { every { apply(any<DataSeriesEntity>()) } returns false }

            // when
            val result = dataSeriesService.update(
                tenant = "my-tenant",
                username = "my-user",
                reference = "my-data-series",
                listOf(patch1, patch2)
            )

            // then
            assertThat(result).all {
                prop(DataSeries::reference).isEqualTo("my-data-series")
                prop(DataSeries::creator).isEqualTo("the-creator")
                prop(DataSeries::displayName).isEqualTo("the-name")
                prop(DataSeries::sharingMode).isEqualTo(SharingMode.WRITE)
                prop(DataSeries::dataType).isEqualTo(DataType.EVENTS)
                prop(DataSeries::valueName).isEqualTo("my-event")
                prop(DataSeries::color).isEqualTo("#FF761C")
                prop(DataSeries::filters).isEqualTo(
                    setOf(DataSeriesFilter("field-1", QueryClauseOperator.IS_IN, "A,B"))
                )
                prop(DataSeries::fieldName).isEqualTo("the field")
                prop(DataSeries::aggregationOperation).isEqualTo(QueryAggregationOperator.AVERAGE)
                prop(DataSeries::timeframeUnit).isEqualTo(Duration.ofSeconds(2))
                prop(DataSeries::displayFormat).isEqualTo("#0.000")
                prop(DataSeries::colorOpacity).isNull()
            }
            coVerifyOrder {
                dataSeriesRepository.findByTenantAndReference(tenant = "my-tenant", reference = "my-data-series")
                userProvider.findUsernameById(3912L)
                patch1.apply(refEq(entity))
                patch2.apply(refEq(entity))
            }
            coVerifyNever { dataSeriesRepository.update(any()) }
            confirmVerified(dataProvider)
        }

    @Test
    internal fun `should update the data series when owned if not shared`() =
        testDispatcherProvider.runTest {
            // given
            coEvery {
                dataSeriesRepository.existsByTenantReferenceAndDisplayNameAndIdNot(
                    any(),
                    any(),
                    any()
                )
            } returns false
            coEvery { dataSeriesRepository.update(any()) } returnsArgument 0
            coEvery { dataProvider.createQuery("my-tenant", DataType.EVENTS, any()) } returns "the new query"
            coEvery { dataProvider.listFields("my-tenant", DataType.EVENTS, "my-event") } returns EVENT_FIELDS
            val entity = DataSeriesEntity(
                id = 6432,
                version = Instant.now(),
                reference = "my-data-series",
                tenantId = -1,
                creatorId = 3912L,
                displayName = "the-name",
                dataType = DataType.EVENTS,
                valueName = "my-event",
                sharingMode = SharingMode.NONE,
                color = "#FF761C",
                filters = setOf(DataSeriesFilterEntity("field-1", QueryClauseOperator.IS_IN, "A,B")),
                fieldName = "the field",
                aggregationOperation = QueryAggregationOperator.AVERAGE,
                timeframeUnitMs = 2_000,
                displayFormat = "#0.000",
                query = "the query"
            )
            coEvery {
                dataSeriesRepository.findByTenantAndReference(
                    "my-tenant",
                    "my-data-series"
                )
            } returns entity
            coEvery { userProvider.findUsernameById(3912L) } returns "the-creator"
            val patch1 = mockk<DataSeriesPatch> { every { apply(any<DataSeriesEntity>()) } returns true }
            val patch2 = mockk<DataSeriesPatch> { every { apply(any<DataSeriesEntity>()) } returns false }

            // when
            val result = dataSeriesService.update(
                tenant = "my-tenant",
                username = "the-creator",
                reference = "my-data-series",
                listOf(patch1, patch2)
            )

            // then
            assertThat(result).all {
                prop(DataSeries::reference).isEqualTo("my-data-series")
                prop(DataSeries::creator).isEqualTo("the-creator")
                prop(DataSeries::displayName).isEqualTo("the-name")
                prop(DataSeries::sharingMode).isEqualTo(SharingMode.NONE)
                prop(DataSeries::dataType).isEqualTo(DataType.EVENTS)
                prop(DataSeries::valueName).isEqualTo("my-event")
                prop(DataSeries::color).isEqualTo("#FF761C")
                prop(DataSeries::filters).isEqualTo(
                    setOf(
                        DataSeriesFilter(
                            "field-1",
                            QueryClauseOperator.IS_IN,
                            "A,B"
                        )
                    )
                )
                prop(DataSeries::fieldName).isEqualTo("the field")
                prop(DataSeries::aggregationOperation).isEqualTo(QueryAggregationOperator.AVERAGE)
                prop(DataSeries::timeframeUnit).isEqualTo(Duration.ofSeconds(2))
                prop(DataSeries::displayFormat).isEqualTo("#0.000")
                prop(DataSeries::colorOpacity).isNull()
            }
            coVerifyOrder {
                dataSeriesRepository.findByTenantAndReference(tenant = "my-tenant", reference = "my-data-series")
                userProvider.findUsernameById(3912L)
                patch1.apply(refEq(entity))
                patch2.apply(refEq(entity))
                dataSeriesRepository.existsByTenantReferenceAndDisplayNameAndIdNot("my-tenant", "the-name", 6432)
                dataSeriesRepository.update(refEq(entity))
            }
        }

    @Test
    internal fun `should not update the data series when shared in read`() = testDispatcherProvider.runTest {
        // given
        coEvery {
            dataSeriesRepository.findByTenantAndReference(
                "my-tenant",
                "my-data-series"
            )
        } returns DataSeriesEntity(
            id = 6432,
            version = Instant.now(),
            reference = "my-data-series",
            tenantId = -1,
            creatorId = 3912L,
            displayName = "the-name",
            dataType = DataType.EVENTS,
            valueName = "my-event",
            sharingMode = SharingMode.READONLY,
            color = "#FF761C",
            filters = setOf(DataSeriesFilterEntity("field-1", QueryClauseOperator.IS_IN, "A,B")),
            fieldName = "the field",
            aggregationOperation = QueryAggregationOperator.AVERAGE,
            timeframeUnitMs = 2_000,
            displayFormat = "#0.000",
            query = "the query"
        )
        coEvery { userProvider.findUsernameById(3912L) } returns "the-creator"

        // when
        val exception = assertThrows<HttpStatusException> {
            dataSeriesService.update(
                tenant = "my-tenant",
                username = "the-user",
                reference = "my-data-series",
                emptyList()
            )
        }

        // then
        assertThat(exception.status).isEqualTo(HttpStatus.FORBIDDEN)
    }

    @Test
    internal fun `should not update the data series when not shared`() = testDispatcherProvider.runTest {
        // given
        coEvery {
            dataSeriesRepository.findByTenantAndReference(
                "my-tenant",
                "my-data-series"
            )
        } returns DataSeriesEntity(
            id = 6432,
            version = Instant.now(),
            reference = "my-data-series",
            tenantId = -1,
            creatorId = 3912L,
            displayName = "the-name",
            dataType = DataType.EVENTS,
            valueName = "my-event",
            sharingMode = SharingMode.NONE,
            color = "#FF761C",
            filters = setOf(DataSeriesFilterEntity("field-1", QueryClauseOperator.IS_IN, "A,B")),
            fieldName = "the field",
            aggregationOperation = QueryAggregationOperator.AVERAGE,
            timeframeUnitMs = 2_000,
            displayFormat = "#0.000",
            query = "the query"
        )
        coEvery { userProvider.findUsernameById(3912L) } returns "the-creator"

        // when
        val exception = assertThrows<HttpStatusException> {
            dataSeriesService.update(
                tenant = "my-tenant",
                username = "the-user",
                reference = "my-data-series",
                emptyList()
            )
        }

        // then
        assertThat(exception.status).isEqualTo(HttpStatus.FORBIDDEN)
    }

    @Test
    internal fun `should not update the data series when another one exists with the same name in the tenant`() =
        testDispatcherProvider.runTest {
            // given
            coEvery {
                dataSeriesRepository.existsByTenantReferenceAndDisplayNameAndIdNot(
                    any(),
                    any(),
                    any()
                )
            } returns true
            coEvery {
                dataSeriesRepository.findByTenantAndReference(
                    "my-tenant",
                    "my-data-series"
                )
            } returns DataSeriesEntity(
                id = 6432,
                version = Instant.now(),
                reference = "my-data-series",
                tenantId = -1,
                creatorId = 3912L,
                displayName = "the-name",
                dataType = DataType.EVENTS,
                valueName = "my-event",
                sharingMode = SharingMode.READONLY,
                color = "#FF761C",
                filters = setOf(DataSeriesFilterEntity("field-1", QueryClauseOperator.IS_IN, "A,B")),
                fieldName = "the field",
                aggregationOperation = QueryAggregationOperator.AVERAGE,
                timeframeUnitMs = 2_000,
                displayFormat = "#0.000",
                query = "the query"
            )
            coEvery { userProvider.findUsernameById(3912L) } returns "the-creator"

            // when
            val exception = assertThrows<HttpStatusException> {
                dataSeriesService.update(
                    tenant = "my-tenant",
                    username = "the-user",
                    reference = "my-data-series",
                    emptyList()
                )
            }

            // then
            assertThat(exception.status).isEqualTo(HttpStatus.FORBIDDEN)
        }

    @Test
    internal fun `should delete the data series when shared in write`() = testDispatcherProvider.runTest {
        // given
        coEvery { dataSeriesRepository.deleteAll(any()) } returns 1
        coEvery { dataSeriesRepository.deleteAllByReference(any()) } returns 1
        coEvery {
            dataSeriesRepository.findAllUpdatableReferencesByTenantAndReferences(
                "my-tenant",
                setOf("my-data-series"),
                "my-user"
            )
        } returns listOf("my-data-series")

        // when
        dataSeriesService.delete(tenant = "my-tenant", username = "my-user", references = setOf("my-data-series"))

        // then
        coVerifyOrder {
            dataSeriesRepository.findAllUpdatableReferencesByTenantAndReferences(
                tenant = "my-tenant",
                references = setOf("my-data-series"),
                "my-user"
            )
            dataSeriesRepository.deleteAllByReference(eq(setOf("my-data-series")))
        }
    }

    @Test
    internal fun `should delete the data series when owned if not shared`() = testDispatcherProvider.runTest {
        // given
        coEvery { dataSeriesRepository.deleteAllByReference(any()) } returns 1
        coEvery {
            dataSeriesRepository.findAllUpdatableReferencesByTenantAndReferences(
                "my-tenant",
                setOf("my-data-series"),
                "the-creator"
            )
        } returns listOf("my-data-series")
        coEvery { userProvider.findUsernameById(3912L) } returns "the-creator"

        // when
        dataSeriesService.delete(tenant = "my-tenant", username = "the-creator", references = setOf("my-data-series"))

        // then
        coVerifyOrder {
            dataSeriesRepository.findAllUpdatableReferencesByTenantAndReferences(
                tenant = "my-tenant",
                references = setOf("my-data-series"),
                "the-creator"
            )
            dataSeriesRepository.deleteAllByReference(eq(setOf("my-data-series")))
        }
    }

    @Test
    internal fun `should not delete the data series when shared in read`() = testDispatcherProvider.runTest {
        // given
        coEvery {
            dataSeriesRepository.findAllUpdatableReferencesByTenantAndReferences(
                "my-tenant",
                setOf("my-data-series"),
                "the-user"
            )
        } returns listOf("my-data-series-2")

        // when
        val exception = assertThrows<HttpStatusException> {
            dataSeriesService.delete(tenant = "my-tenant", username = "the-user", references = setOf("my-data-series"))
        }

        // then
        assertThat(exception.status).isEqualTo(HttpStatus.FORBIDDEN)
    }

    @Test
    internal fun `should not delete the data series when not shared`() = testDispatcherProvider.runTest {
        // given
        coEvery {
            dataSeriesRepository.findAllUpdatableReferencesByTenantAndReferences(
                "my-tenant",
                setOf("my-data-series"),
                "the-user"
            )
        } returns listOf("")
        coEvery { dataSeriesRepository.deleteAllByReference(any()) } returns 1

        // when
        val exception = assertThrows<HttpStatusException> {
            dataSeriesService.delete(tenant = "my-tenant", username = "the-user", references = setOf("my-data-series"))
        }

        // then
        assertThat(exception.status).isEqualTo(HttpStatus.FORBIDDEN)
    }

    @Test
    internal fun `should return the searched data series from the repository with default sorting and no filter`() =
        testDispatcherProvider.run {
            // given
            val dataSeries1 = relaxedMockk<DataSeries>()
            val dataSeries2 = relaxedMockk<DataSeries>()
            val dataSeriesEntity1 = relaxedMockk<DataSeriesEntity> {
                every { creatorId } returns 12
                every { toModel("User 1") } returns dataSeries1
            }
            val dataSeriesEntity2 = relaxedMockk<DataSeriesEntity> {
                every { creatorId } returns 34
                every { toModel("User 2") } returns dataSeries2
            }
            coEvery { userProvider.findIdAndDisplayNameByIdIn(setOf(12L, 34L)) } returns listOf(
                mockk { every { id } returns 12L; every { displayName } returns "User 1" },
                mockk { every { id } returns 34L; every { displayName } returns "User 2" }
            )
            val pageable = Pageable.from(0, 20, Sort.of(Sort.Order("data_series_entity_.display_name")))
            val page = Page.of(listOf(dataSeriesEntity1, dataSeriesEntity2), pageable, 2)
            coEvery {
                dataSeriesRepository.searchDataSeries(
                    tenant = "my-tenant",
                    username = "user",
                    pageable = pageable
                )
            } returns page

            // when
            val result = dataSeriesService.searchDataSeries(
                tenant = "my-tenant",
                username = "user",
                campaignKey = null,
                filters = emptyList(),
                sort = null,
                page = 0,
                size = 20
            )

            // then
            assertThat(result).all {
                prop(io.qalipsis.api.query.Page<DataSeries>::page).isEqualTo(0)
                prop(io.qalipsis.api.query.Page<DataSeries>::totalPages).isEqualTo(1)
                prop(io.qalipsis.api.query.Page<DataSeries>::totalElements).isEqualTo(2)
                prop(io.qalipsis.api.query.Page<DataSeries>::elements).all {
                    hasSize(2)
                    containsExactly(dataSeries1, dataSeries2)
                }
            }
            coVerifyOrder {
                dataSeriesRepository.searchDataSeries(tenant = "my-tenant", username = "user", pageable = pageable)
            }
            confirmVerified(dataSeriesRepository)
        }

    @Test
    internal fun `should return the searched data series from the repository with specified sorting and no filter`() =
        testDispatcherProvider.run {
            // given
            val dataSeries1 = relaxedMockk<DataSeries>()
            val dataSeries2 = relaxedMockk<DataSeries>()
            val dataSeriesEntity1 = relaxedMockk<DataSeriesEntity> {
                every { creatorId } returns 12
                every { toModel("User 1") } returns dataSeries1
            }
            val dataSeriesEntity2 = relaxedMockk<DataSeriesEntity> {
                every { creatorId } returns 34
                every { toModel("User 2") } returns dataSeries2
            }
            coEvery { userProvider.findIdAndDisplayNameByIdIn(setOf(12L, 34L)) } returns listOf(
                mockk { every { id } returns 12L; every { displayName } returns "User 1" },
                mockk { every { id } returns 34L; every { displayName } returns "User 2" }
            )
            val pageable = Pageable.from(0, 20, Sort.of(Sort.Order.asc("data_series_entity_.field_name", true)))
            val page = Page.of(listOf(dataSeriesEntity1, dataSeriesEntity2), pageable, 2)
            coEvery {
                dataSeriesRepository.searchDataSeries(
                    tenant = "my-tenant",
                    username = "user",
                    pageable = pageable
                )
            } returns page

            // when
            val result = dataSeriesService.searchDataSeries(
                tenant = "my-tenant",
                username = "user",
                campaignKey = null,
                filters = emptyList(),
                sort = "fieldName",
                page = 0,
                size = 20
            )

            // then
            assertThat(result).all {
                prop(io.qalipsis.api.query.Page<DataSeries>::page).isEqualTo(0)
                prop(io.qalipsis.api.query.Page<DataSeries>::totalPages).isEqualTo(1)
                prop(io.qalipsis.api.query.Page<DataSeries>::totalElements).isEqualTo(2)
                prop(io.qalipsis.api.query.Page<DataSeries>::elements).all {
                    hasSize(2)
                    containsExactly(dataSeries1, dataSeries2)
                }
            }
            coVerifyOrder {
                dataSeriesRepository.searchDataSeries(tenant = "my-tenant", username = "user", pageable = pageable)
            }
            confirmVerified(dataSeriesRepository)
        }

    @Test
    internal fun `should return the searched data series from the repository with specified filters and default sort`() =
        testDispatcherProvider.run {
            // given
            val filter1 = "%Un%u_%"
            val filter2 = "%u_Er%"
            val dataSeries1 = relaxedMockk<DataSeries>()
            val dataSeries2 = relaxedMockk<DataSeries>()
            val dataSeriesEntity1 = relaxedMockk<DataSeriesEntity> {
                every { creatorId } returns 12
                every { toModel("User 1") } returns dataSeries1
            }
            val dataSeriesEntity2 = relaxedMockk<DataSeriesEntity> {
                every { creatorId } returns 34
                every { toModel("User 2") } returns dataSeries2
            }
            coEvery { userProvider.findIdAndDisplayNameByIdIn(setOf(12L, 34L)) } returns listOf(
                mockk { every { id } returns 12L; every { displayName } returns "User 1" },
                mockk { every { id } returns 34L; every { displayName } returns "User 2" }
            )
            val pageable = Pageable.from(0, 20, Sort.of(Sort.Order("data_series_entity_.display_name")))
            val page = Page.of(listOf(dataSeriesEntity1, dataSeriesEntity2), Pageable.from(0, 20), 2)
            coEvery {
                dataSeriesRepository.searchDataSeries(
                    tenant = "my-tenant",
                    username = "user",
                    filters = listOf(filter1, filter2),
                    pageable = pageable
                )
            } returns page

            // when
            val result =
                dataSeriesService.searchDataSeries(
                    tenant = "my-tenant",
                    username = "user",
                    campaignKey = null,
                    filters = listOf("Un*u_", "u_Er"),
                    sort = null,
                    page = 0,
                    size = 20
                )

            // then
            assertThat(result).all {
                prop(io.qalipsis.api.query.Page<DataSeries>::page).isEqualTo(0)
                prop(io.qalipsis.api.query.Page<DataSeries>::totalPages).isEqualTo(1)
                prop(io.qalipsis.api.query.Page<DataSeries>::totalElements).isEqualTo(2)
                prop(io.qalipsis.api.query.Page<DataSeries>::elements).all {
                    hasSize(2)
                    containsExactly(dataSeries1, dataSeries2)
                }
            }
            coVerifyOrder {
                dataSeriesRepository.searchDataSeries(
                    tenant = "my-tenant",
                    username = "user",
                    filters = listOf(filter1, filter2),
                    pageable = pageable
                )
            }
            confirmVerified(dataSeriesRepository)
        }

    @Test
    internal fun `should return the searched data series from the repository with specified sorting and filters`() =
        testDispatcherProvider.run {
            // given
            val filter1 = "%F_oo%"
            val filter2 = "%Us_r%"
            val dataSeries1 = relaxedMockk<DataSeries>()
            val dataSeries2 = relaxedMockk<DataSeries>()
            val dataSeriesEntity1 = relaxedMockk<DataSeriesEntity> {
                every { creatorId } returns 12
                every { toModel("User 1") } returns dataSeries1
            }
            val dataSeriesEntity2 = relaxedMockk<DataSeriesEntity> {
                every { creatorId } returns 34
                every { toModel("User 2") } returns dataSeries2
            }
            coEvery { userProvider.findIdAndDisplayNameByIdIn(setOf(12L, 34L)) } returns listOf(
                mockk { every { id } returns 12L; every { displayName } returns "User 1" },
                mockk { every { id } returns 34L; every { displayName } returns "User 2" }
            )
            val pageable = Pageable.from(0, 20, Sort.of(Sort.Order.asc("data_series_entity_.field_name", true)))
            val page = Page.of(listOf(dataSeriesEntity1, dataSeriesEntity2), Pageable.from(0, 20), 2)
            coEvery {
                dataSeriesRepository.searchDataSeries(
                    tenant = "my-tenant",
                    username = "user",
                    filters = listOf(filter1, filter2),
                    pageable = pageable
                )
            } returns page

            // when
            val result =
                dataSeriesService.searchDataSeries(
                    tenant = "my-tenant",
                    username = "user",
                    campaignKey = null,
                    filters = listOf("F_oo", "Us_r"),
                    sort = "fieldName",
                    page = 0,
                    size = 20
                )

            // then
            assertThat(result).all {
                prop(io.qalipsis.api.query.Page<DataSeries>::page).isEqualTo(0)
                prop(io.qalipsis.api.query.Page<DataSeries>::totalPages).isEqualTo(1)
                prop(io.qalipsis.api.query.Page<DataSeries>::totalElements).isEqualTo(2)
                prop(io.qalipsis.api.query.Page<DataSeries>::elements).all {
                    hasSize(2)
                    containsExactly(dataSeries1, dataSeries2)
                }
            }
            coVerifyOrder {
                dataSeriesRepository.searchDataSeries(
                    tenant = "my-tenant",
                    username = "user",
                    filters = listOf(filter1, filter2),
                    pageable = pageable
                )
            }
            confirmVerified(dataSeriesRepository)
        }

    @Test
    internal fun `should return the searched data series for a campaign from the repository with default sorting and no filter`() =
        testDispatcherProvider.run {
            // given
            val dataSeriesService = DataSeriesServiceImpl(
                dataSeriesRepository,
                tenantProvider,
                userProvider,
                idGenerator,
                dataProvider,
                this
            )
            val dataSeries1 = relaxedMockk<DataSeries>()
            val dataSeries2 = relaxedMockk<DataSeries>()
            val dataSeriesEntity1 = relaxedMockk<DataSeriesEntity> {
                every { creatorId } returns 12
                every { toModel("User 1") } returns dataSeries1
            }
            val dataSeriesEntity2 = relaxedMockk<DataSeriesEntity> {
                every { creatorId } returns 34
                every { toModel("User 2") } returns dataSeries2
            }
            coEvery { userProvider.findIdAndDisplayNameByIdIn(setOf(12L, 34L)) } returns listOf(
                mockk { every { id } returns 12L; every { displayName } returns "User 1" },
                mockk { every { id } returns 34L; every { displayName } returns "User 2" }
            )
            val pageable = Pageable.from(0, 20, Sort.of(Sort.Order("data_series_entity_.display_name")))
            val page = Page.of(listOf(dataSeriesEntity1, dataSeriesEntity2), pageable, 2)
            coEvery {
                dataSeriesRepository.searchDataSeriesForDataNames(
                    tenant = "my-tenant",
                    username = "user",
                    eventNames = any(),
                    meterNames = any(),
                    pageable = pageable
                )
            } returns page
            coEvery {
                dataProvider.searchNames(
                    any(),
                    DataType.EVENTS,
                    any(),
                    any(),
                    any()
                )
            } returns listOf("my-event-1", "my-event-2")
            coEvery {
                dataProvider.searchNames(
                    any(),
                    DataType.METERS,
                    any(),
                    any(),
                    any()
                )
            } returns listOf("my-meter-1", "my-meter-2")

            // when
            val result = dataSeriesService.searchDataSeries(
                tenant = "my-tenant",
                username = "user",
                campaignKey = "my-campaign",
                filters = emptyList(),
                sort = null,
                page = 0,
                size = 20
            )

            // then
            assertThat(result).all {
                prop(io.qalipsis.api.query.Page<DataSeries>::page).isEqualTo(0)
                prop(io.qalipsis.api.query.Page<DataSeries>::totalPages).isEqualTo(1)
                prop(io.qalipsis.api.query.Page<DataSeries>::totalElements).isEqualTo(2)
                prop(io.qalipsis.api.query.Page<DataSeries>::elements).all {
                    hasSize(2)
                    containsExactly(dataSeries1, dataSeries2)
                }
            }
            coVerifyOrder {
                dataSeriesRepository.searchDataSeriesForDataNames(
                    tenant = "my-tenant",
                    username = "user",
                    eventNames = setOf("my-event-1", "my-event-2"),
                    meterNames = setOf("my-meter-1", "my-meter-2"),
                    pageable = pageable
                )
            }
            confirmVerified(dataSeriesRepository)
        }

    @Test
    internal fun `should return the searched data series for a campaign from the repository when no events nor meters are found`() =
        testDispatcherProvider.run {
            // given
            val dataSeriesService = DataSeriesServiceImpl(
                dataSeriesRepository,
                tenantProvider,
                userProvider,
                idGenerator,
                dataProvider,
                this
            )
            val dataSeries1 = relaxedMockk<DataSeries>()
            val dataSeries2 = relaxedMockk<DataSeries>()
            val dataSeriesEntity1 = relaxedMockk<DataSeriesEntity> {
                every { creatorId } returns 12
                every { toModel("User 1") } returns dataSeries1
            }
            val dataSeriesEntity2 = relaxedMockk<DataSeriesEntity> {
                every { creatorId } returns 34
                every { toModel("User 2") } returns dataSeries2
            }
            coEvery { userProvider.findIdAndDisplayNameByIdIn(setOf(12L, 34L)) } returns listOf(
                mockk { every { id } returns 12L; every { displayName } returns "User 1" },
                mockk { every { id } returns 34L; every { displayName } returns "User 2" }
            )
            val pageable = Pageable.from(0, 20, Sort.of(Sort.Order("data_series_entity_.display_name")))
            val page = Page.of(listOf(dataSeriesEntity1, dataSeriesEntity2), pageable, 2)
            coEvery {
                dataSeriesRepository.searchDataSeriesForDataNames(
                    tenant = "my-tenant",
                    username = "user",
                    eventNames = any(),
                    meterNames = any(),
                    pageable = pageable
                )
            } returns page
            coEvery {
                dataProvider.searchNames(
                    any(),
                    DataType.EVENTS,
                    any(),
                    any(),
                    any()
                )
            } returns emptyList()
            coEvery {
                dataProvider.searchNames(
                    any(),
                    DataType.METERS,
                    any(),
                    any(),
                    any()
                )
            } returns emptyList()

            // when
            val result = dataSeriesService.searchDataSeries(
                tenant = "my-tenant",
                username = "user",
                campaignKey = "my-campaign",
                filters = emptyList(),
                sort = null,
                page = 0,
                size = 20
            )

            // then
            assertThat(result).all {
                prop(io.qalipsis.api.query.Page<DataSeries>::page).isEqualTo(0)
                prop(io.qalipsis.api.query.Page<DataSeries>::totalPages).isEqualTo(1)
                prop(io.qalipsis.api.query.Page<DataSeries>::totalElements).isEqualTo(2)
                prop(io.qalipsis.api.query.Page<DataSeries>::elements).all {
                    hasSize(2)
                    containsExactly(dataSeries1, dataSeries2)
                }
            }
            coVerifyOrder {
                dataSeriesRepository.searchDataSeriesForDataNames(
                    tenant = "my-tenant",
                    username = "user",
                    eventNames = emptySet(),
                    meterNames = emptySet(),
                    pageable = pageable
                )
            }
            confirmVerified(dataSeriesRepository)
        }

    @Test
    internal fun `should return the searched data series for a campaign from the repository with specified sorting and no filter`() =
        testDispatcherProvider.run {
            // given
            val dataSeriesService = DataSeriesServiceImpl(
                dataSeriesRepository,
                tenantProvider,
                userProvider,
                idGenerator,
                dataProvider,
                this
            )
            val dataSeries1 = relaxedMockk<DataSeries>()
            val dataSeries2 = relaxedMockk<DataSeries>()
            val dataSeriesEntity1 = relaxedMockk<DataSeriesEntity> {
                every { creatorId } returns 12
                every { toModel("User 1") } returns dataSeries1
            }
            val dataSeriesEntity2 = relaxedMockk<DataSeriesEntity> {
                every { creatorId } returns 34
                every { toModel("User 2") } returns dataSeries2
            }
            coEvery { userProvider.findIdAndDisplayNameByIdIn(setOf(12L, 34L)) } returns listOf(
                mockk { every { id } returns 12L; every { displayName } returns "User 1" },
                mockk { every { id } returns 34L; every { displayName } returns "User 2" }
            )
            val pageable = Pageable.from(0, 20, Sort.of(Sort.Order.asc("data_series_entity_.field_name", true)))
            val page = Page.of(listOf(dataSeriesEntity1, dataSeriesEntity2), pageable, 2)
            coEvery {
                dataSeriesRepository.searchDataSeriesForDataNames(
                    tenant = "my-tenant",
                    username = "user",
                    eventNames = any(),
                    meterNames = any(),
                    pageable = pageable
                )
            } returns page
            coEvery {
                dataProvider.searchNames(
                    any(),
                    DataType.EVENTS,
                    any(),
                    any(),
                    any()
                )
            } returns listOf("my-event-1", "my-event-2")
            coEvery {
                dataProvider.searchNames(
                    any(),
                    DataType.METERS,
                    any(),
                    any(),
                    any()
                )
            } returns listOf("my-meter-1", "my-meter-2")

            // when
            val result = dataSeriesService.searchDataSeries(
                tenant = "my-tenant",
                username = "user",
                campaignKey = "my-campaign",
                filters = emptyList(),
                sort = "fieldName",
                page = 0,
                size = 20
            )

            // then
            assertThat(result).all {
                prop(io.qalipsis.api.query.Page<DataSeries>::page).isEqualTo(0)
                prop(io.qalipsis.api.query.Page<DataSeries>::totalPages).isEqualTo(1)
                prop(io.qalipsis.api.query.Page<DataSeries>::totalElements).isEqualTo(2)
                prop(io.qalipsis.api.query.Page<DataSeries>::elements).all {
                    hasSize(2)
                    containsExactly(dataSeries1, dataSeries2)
                }
            }
            coVerifyOnce {
                dataProvider.searchNames(
                    tenant = "my-tenant",
                    dataType = DataType.EVENTS,
                    campaignKey = "my-campaign",
                    filters = emptyList(),
                    size = 10000
                )
                dataProvider.searchNames(
                    tenant = "my-tenant",
                    dataType = DataType.METERS,
                    campaignKey = "my-campaign",
                    filters = emptyList(),
                    size = 10000
                )
                dataSeriesRepository.searchDataSeriesForDataNames(
                    tenant = "my-tenant",
                    username = "user",
                    eventNames = setOf("my-event-1", "my-event-2"),
                    meterNames = setOf("my-meter-1", "my-meter-2"),
                    pageable = pageable
                )
            }
            confirmVerified(dataSeriesRepository)
        }

    @Test
    internal fun `should return the searched data series for a campaign  from the repository with specified filters and default sort`() =
        testDispatcherProvider.run {
            // given
            val dataSeriesService = DataSeriesServiceImpl(
                dataSeriesRepository,
                tenantProvider,
                userProvider,
                idGenerator,
                dataProvider,
                this
            )
            val filter1 = "%Un%u_%"
            val filter2 = "%u_Er%"
            val dataSeries1 = relaxedMockk<DataSeries>()
            val dataSeries2 = relaxedMockk<DataSeries>()
            val dataSeriesEntity1 = relaxedMockk<DataSeriesEntity> {
                every { creatorId } returns 12
                every { toModel("User 1") } returns dataSeries1
            }
            val dataSeriesEntity2 = relaxedMockk<DataSeriesEntity> {
                every { creatorId } returns 34
                every { toModel("User 2") } returns dataSeries2
            }
            coEvery { userProvider.findIdAndDisplayNameByIdIn(setOf(12L, 34L)) } returns listOf(
                mockk { every { id } returns 12L; every { displayName } returns "User 1" },
                mockk { every { id } returns 34L; every { displayName } returns "User 2" }
            )
            val pageable = Pageable.from(0, 20, Sort.of(Sort.Order("data_series_entity_.display_name")))
            val page = Page.of(listOf(dataSeriesEntity1, dataSeriesEntity2), Pageable.from(0, 20), 2)
            coEvery {
                dataSeriesRepository.searchDataSeriesForDataNames(
                    tenant = "my-tenant",
                    username = "user",
                    eventNames = any(),
                    meterNames = any(),
                    filters = listOf(filter1, filter2),
                    pageable = pageable
                )
            } returns page
            coEvery {
                dataProvider.searchNames(
                    any(),
                    DataType.EVENTS,
                    any(),
                    any(),
                    any()
                )
            } returns listOf("my-event-1", "my-event-2")
            coEvery {
                dataProvider.searchNames(
                    any(),
                    DataType.METERS,
                    any(),
                    any(),
                    any()
                )
            } returns listOf("my-meter-1", "my-meter-2")

            // when
            val result =
                dataSeriesService.searchDataSeries(
                    tenant = "my-tenant",
                    username = "user",
                    campaignKey = "my-campaign",
                    filters = listOf("Un*u_", "u_Er"),
                    sort = null,
                    page = 0,
                    size = 20
                )

            // then
            assertThat(result).all {
                prop(io.qalipsis.api.query.Page<DataSeries>::page).isEqualTo(0)
                prop(io.qalipsis.api.query.Page<DataSeries>::totalPages).isEqualTo(1)
                prop(io.qalipsis.api.query.Page<DataSeries>::totalElements).isEqualTo(2)
                prop(io.qalipsis.api.query.Page<DataSeries>::elements).all {
                    hasSize(2)
                    containsExactly(dataSeries1, dataSeries2)
                }
            }
            coVerifyOnce {
                dataProvider.searchNames(
                    tenant = "my-tenant",
                    dataType = DataType.EVENTS,
                    campaignKey = "my-campaign",
                    filters = emptyList(),
                    size = 10000
                )
                dataProvider.searchNames(
                    tenant = "my-tenant",
                    dataType = DataType.METERS,
                    campaignKey = "my-campaign",
                    filters = emptyList(),
                    size = 10000
                )
                dataSeriesRepository.searchDataSeriesForDataNames(
                    tenant = "my-tenant",
                    username = "user",
                    eventNames = setOf("my-event-1", "my-event-2"),
                    meterNames = setOf("my-meter-1", "my-meter-2"),
                    filters = listOf(filter1, filter2),
                    pageable = pageable
                )
            }
            confirmVerified(dataSeriesRepository)
        }

    @Test
    internal fun `should return the searched data series for a campaign from the repository with specified sorting and filters`() =
        testDispatcherProvider.run {
            // given
            val dataSeriesService = DataSeriesServiceImpl(
                dataSeriesRepository,
                tenantProvider,
                userProvider,
                idGenerator,
                dataProvider,
                this
            )
            val filter1 = "%F_oo%"
            val filter2 = "%Us_r%"
            val dataSeries1 = relaxedMockk<DataSeries>()
            val dataSeries2 = relaxedMockk<DataSeries>()
            val dataSeriesEntity1 = relaxedMockk<DataSeriesEntity> {
                every { creatorId } returns 12
                every { toModel("User 1") } returns dataSeries1
            }
            val dataSeriesEntity2 = relaxedMockk<DataSeriesEntity> {
                every { creatorId } returns 34
                every { toModel("User 2") } returns dataSeries2
            }
            coEvery { userProvider.findIdAndDisplayNameByIdIn(setOf(12L, 34L)) } returns listOf(
                mockk { every { id } returns 12L; every { displayName } returns "User 1" },
                mockk { every { id } returns 34L; every { displayName } returns "User 2" }
            )
            val pageable = Pageable.from(0, 20, Sort.of(Sort.Order.asc("data_series_entity_.field_name", true)))
            val page = Page.of(listOf(dataSeriesEntity1, dataSeriesEntity2), Pageable.from(0, 20), 2)
            coEvery {
                dataSeriesRepository.searchDataSeriesForDataNames(
                    tenant = "my-tenant",
                    username = "user",
                    eventNames = any(),
                    meterNames = any(),
                    filters = listOf(filter1, filter2),
                    pageable = pageable
                )
            } returns page
            coEvery {
                dataProvider.searchNames(
                    any(),
                    DataType.EVENTS,
                    any(),
                    any(),
                    any()
                )
            } returns listOf("my-event-1", "my-event-2")
            coEvery {
                dataProvider.searchNames(
                    any(),
                    DataType.METERS,
                    any(),
                    any(),
                    any()
                )
            } returns listOf("my-meter-1", "my-meter-2")

            // when
            val result =
                dataSeriesService.searchDataSeries(
                    tenant = "my-tenant",
                    username = "user",
                    campaignKey = "my-campaign",
                    filters = listOf("F_oo", "Us_r"),
                    sort = "fieldName",
                    page = 0,
                    size = 20
                )

            // then
            assertThat(result).all {
                prop(io.qalipsis.api.query.Page<DataSeries>::page).isEqualTo(0)
                prop(io.qalipsis.api.query.Page<DataSeries>::totalPages).isEqualTo(1)
                prop(io.qalipsis.api.query.Page<DataSeries>::totalElements).isEqualTo(2)
                prop(io.qalipsis.api.query.Page<DataSeries>::elements).all {
                    hasSize(2)
                    containsExactly(dataSeries1, dataSeries2)
                }
            }
            coVerifyOnce {
                dataProvider.searchNames(
                    tenant = "my-tenant",
                    dataType = DataType.EVENTS,
                    campaignKey = "my-campaign",
                    filters = emptyList(),
                    size = 10000
                )
                dataProvider.searchNames(
                    tenant = "my-tenant",
                    dataType = DataType.METERS,
                    campaignKey = "my-campaign",
                    filters = emptyList(),
                    size = 10000
                )
                dataProvider.searchNames(
                    tenant = "my-tenant",
                    dataType = DataType.EVENTS,
                    campaignKey = "my-campaign",
                    filters = emptyList(),
                    size = 10000
                )
                dataProvider.searchNames(
                    tenant = "my-tenant",
                    dataType = DataType.METERS,
                    campaignKey = "my-campaign",
                    filters = emptyList(),
                    size = 10000
                )
                dataSeriesRepository.searchDataSeriesForDataNames(
                    tenant = "my-tenant",
                    username = "user",
                    eventNames = setOf("my-event-1", "my-event-2"),
                    meterNames = setOf("my-meter-1", "my-meter-2"),
                    filters = listOf(filter1, filter2),
                    pageable = pageable
                )
            }
            confirmVerified(dataSeriesRepository)
        }

    @Test
    internal fun `should refresh the queries of all the data series and update the db`() =
        testDispatcherProvider.runTest {
            // given
            val dataSeriesServiceImpl = DataSeriesServiceImpl(
                dataSeriesRepository,
                tenantProvider,
                userProvider,
                idGenerator,
                dataProvider,
                this
            )
            val now = Instant.now()
            val dataSeriesEntity1 = DataSeriesEntity(
                id = -1,
                version = now,
                reference = "my-data-series-1",
                tenantId = -1,
                creatorId = 3912L,
                displayName = "the-name-1",
                dataType = DataType.METERS,
                valueName = "my-meter",
                sharingMode = SharingMode.READONLY,
                color = "#FF761C",
                filters = setOf(
                    DataSeriesFilterEntity("field-1", QueryClauseOperator.IS_IN, "A,B"),
                    DataSeriesFilterEntity("count", QueryClauseOperator.IS_GREATER_THAN, "10")
                ),
                fieldName = "the field",
                aggregationOperation = QueryAggregationOperator.COUNT,
                timeframeUnitMs = 2_000,
                displayFormat = "#0.000",
                query = "the query"
            )
            val dataSeriesEntity2 = DataSeriesEntity(
                id = -2,
                version = now,
                reference = "my-data-series-2",
                tenantId = -1,
                creatorId = 3912L,
                displayName = "the-name-2",
                dataType = DataType.EVENTS,
                valueName = "my-event",
                sharingMode = SharingMode.WRITE,
                color = "#FF761C",
                filters = setOf(DataSeriesFilterEntity("field-2", QueryClauseOperator.IS_IN, "B,A")),
                fieldName = "the field",
                aggregationOperation = QueryAggregationOperator.AVERAGE,
                timeframeUnitMs = 2_000,
                displayFormat = "#0.000",
                query = "the query"
            )
            val pageable = Pageable.from(0, 10)
            val dataSeriesEntities = listOf(dataSeriesEntity1, dataSeriesEntity2)
            coEvery { dataSeriesRepository.findAll(any()) } returns Page.of(
                dataSeriesEntities,
                pageable,
                2
            )
            coEvery { dataSeriesRepository.update(any<DataSeriesEntity>()) } answers { firstArg() }
            coEvery { tenantProvider.findReferenceById(any()) } returns "my-tenant"
            coEvery { dataProvider.createQuery("my-tenant", DataType.METERS, any()) } returns "the-updated-query-1"
            coEvery { dataProvider.createQuery("my-tenant", DataType.EVENTS, any()) } returns "the-updated-query-2"
            coEvery { dataProvider.listFields("my-tenant", DataType.METERS, "my-meter") } returns METER_FIELDS
            coEvery { dataProvider.listFields("my-tenant", DataType.EVENTS, "my-event") } returns EVENT_FIELDS
            excludeRecords { dataProvider.toString() }

            // when
            dataSeriesServiceImpl.refresh()

            // then
            coVerify {
                tenantProvider.findReferenceById(-1)
                dataProvider.createQuery("my-tenant", DataType.METERS, withArg {
                    assertThat(it).isDataClassEqualTo(
                        QueryDescription(
                            filters = listOf(
                                QueryClause("tag.field-1", QueryClauseOperator.IS_IN, "A,B"),
                                QueryClause("count", QueryClauseOperator.IS_GREATER_THAN, "10"),
                                QueryClause("name", QueryClauseOperator.IS, "my-meter")
                            ),
                            fieldName = "the field",
                            aggregationOperation = QueryAggregationOperator.COUNT,
                            timeframeUnit = Duration.ofSeconds(2)
                        )
                    )
                })
                dataProvider.createQuery("my-tenant", DataType.EVENTS, withArg {
                    assertThat(it).isDataClassEqualTo(
                        QueryDescription(
                            filters = listOf(
                                QueryClause("tag.field-2", QueryClauseOperator.IS_IN, "B,A"),
                                QueryClause("name", QueryClauseOperator.IS, "my-event")
                            ),
                            fieldName = "the field",
                            aggregationOperation = QueryAggregationOperator.AVERAGE,
                            timeframeUnit = Duration.ofSeconds(2)
                        )
                    )
                })
                dataSeriesRepository.update(dataSeriesEntity1.copy(query = "the-updated-query-1"))
                dataSeriesRepository.update(dataSeriesEntity2.copy(query = "the-updated-query-2"))
            }
        }

    @Test
    internal fun `should remove the query of a data series that cannot be refreshed and refresh the others`() =
        testDispatcherProvider.runTest {
            // given
            val dataSeriesServiceImpl = DataSeriesServiceImpl(
                dataSeriesRepository,
                tenantProvider,
                userProvider,
                idGenerator,
                dataProvider,
                this
            )
            val dataSeriesEntity1 = DataSeriesEntity(
                id = -1,
                version = Instant.now(),
                reference = "my-data-series-1",
                tenantId = -1,
                creatorId = 3912L,
                displayName = "the-name-1",
                dataType = DataType.METERS,
                valueName = "my-meter",
                color = null,
                filters = emptySet(),
                fieldName = "percentile_1'",
                aggregationOperation = QueryAggregationOperator.AVERAGE,
                timeframeUnitMs = null,
                displayFormat = null,
                query = "the former query"
            )
            val dataSeriesEntity2 = dataSeriesEntity1.copy(
                id = -2,
                reference = "my-data-series-2",
                displayName = "the-name-2",
                fieldName = "value"
            )
            coEvery { dataSeriesRepository.findAll(any()) } returns Page.of(
                listOf(dataSeriesEntity1, dataSeriesEntity2),
                Pageable.from(0, 10),
                2
            )
            coEvery { dataSeriesRepository.update(any<DataSeriesEntity>()) } answers { firstArg() }
            coEvery { tenantProvider.findReferenceById(any()) } returns "my-tenant"
            coEvery { dataProvider.listFields("my-tenant", DataType.METERS, "my-meter") } returns METER_FIELDS
            coEvery {
                dataProvider.createQuery("my-tenant", DataType.METERS, match { it.fieldName == "percentile_1'" })
            } throws IllegalArgumentException("Invalid field")
            coEvery {
                dataProvider.createQuery("my-tenant", DataType.METERS, match { it.fieldName == "value" })
            } returns "the-updated-query-2"

            // when
            dataSeriesServiceImpl.refresh()

            // then
            coVerify {
                dataSeriesRepository.update(dataSeriesEntity1.copy(query = null))
                dataSeriesRepository.update(dataSeriesEntity2.copy(query = "the-updated-query-2"))
            }
        }

    @Test
    internal fun `should not delete the data series when one item in the list of retrieved series is not owned by the user or shared`() =
        testDispatcherProvider.runTest {
            // given
            val dataSeriesEntity = DataSeriesEntity(
                reference = "my-data-series",
                tenantId = -1,
                creatorId = 3912L,
                displayName = "the-name",
                dataType = DataType.EVENTS,
                valueName = "my-event",
                sharingMode = SharingMode.READONLY,
                color = "#FF761C",
                filters = setOf(DataSeriesFilterEntity("field-1", QueryClauseOperator.IS_IN, "A,B")),
                fieldName = "the field",
                aggregationOperation = QueryAggregationOperator.AVERAGE,
                timeframeUnitMs = 2_000,
                displayFormat = "#0.000",
                query = "the query"
            )
            val dataSeriesEntity2 = dataSeriesEntity.copy(reference = "user-2-series", creatorId = 4112L)
            coEvery {
                dataSeriesRepository.findAllUpdatableReferencesByTenantAndReferences(
                    "my-tenant",
                    setOf("my-data-series", "user-2-series"),
                    "the-user"
                )
            } returns listOf("my-data-series")

            // when
            val exception = assertThrows<HttpStatusException> {
                dataSeriesService.delete(
                    tenant = "my-tenant",
                    username = "the-user",
                    references = setOf("my-data-series", "user-2-series")
                )
            }

            // then
            assertThat(exception.status).isEqualTo(HttpStatus.FORBIDDEN)
            assertThat(exception.message).isEqualTo("You do not have the permission to delete this data series")
        }

    @Test
    internal fun `should delete a list of valid data series`() = testDispatcherProvider.runTest {
        // given
        coEvery { dataSeriesRepository.deleteAllByReference(any()) } returns 1
        coEvery {
            dataSeriesRepository.findAllUpdatableReferencesByTenantAndReferences(
                "my-tenant",
                setOf("my-data-series1", "my-data-series2", "my-data-series3"),
                "my-user"
            )
        } returns listOf("my-data-series1", "my-data-series2", "my-data-series3")
        coEvery { userProvider.findUsernameById(3912L) } returns "my-user"

        // when
        dataSeriesService.delete(tenant = "my-tenant", username = "my-user", references = setOf("my-data-series1", "my-data-series2", "my-data-series3"))

        // then
        coVerifyOrder {
            dataSeriesRepository.findAllUpdatableReferencesByTenantAndReferences(
                tenant = "my-tenant",
                references = setOf("my-data-series1", "my-data-series2", "my-data-series3"),
                "my-user"
            )
            dataSeriesRepository.deleteAllByReference(eq(setOf("my-data-series1", "my-data-series2", "my-data-series3")))
        }
    }

    private companion object {

        val EVENT_FIELDS = listOf(DataField("number", DataFieldType.NUMBER), DataField("duration_nano", DataFieldType.NUMBER))

        val METER_FIELDS = listOf(DataField("count", DataFieldType.NUMBER), DataField("value", DataFieldType.NUMBER))
    }
}
