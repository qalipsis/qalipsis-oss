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

package io.qalipsis.core.head.jdbc.repository

import assertk.all
import assertk.assertThat
import assertk.assertions.containsExactly
import assertk.assertions.containsOnly
import assertk.assertions.doesNotContain
import assertk.assertions.hasSize
import assertk.assertions.index
import assertk.assertions.isEmpty
import assertk.assertions.isEqualTo
import assertk.assertions.isFalse
import assertk.assertions.isGreaterThanOrEqualTo
import assertk.assertions.isNotNull
import assertk.assertions.isNull
import assertk.assertions.isTrue
import assertk.assertions.prop
import com.qalipsis.core.head.jdbc.entity.TenantEntityForTest
import com.qalipsis.core.head.jdbc.entity.UserEntityForTest
import io.micronaut.data.model.Pageable
import io.micronaut.data.model.Sort
import io.qalipsis.api.query.QueryAggregationOperator
import io.qalipsis.api.query.QueryClauseOperator
import io.qalipsis.core.head.jdbc.entity.DataSeriesEntity
import io.qalipsis.core.head.jdbc.entity.DataSeriesFilterEntity
import io.qalipsis.core.head.jdbc.entity.Defaults
import io.qalipsis.core.head.report.DataType
import io.qalipsis.core.head.report.SharingMode
import io.qalipsis.core.head.utils.SortingUtil
import io.qalipsis.core.postgres.AbstractPostgreSQLTest
import io.qalipsis.test.coroutines.TestDispatcherProvider
import io.micronaut.data.exceptions.DataAccessException
import jakarta.inject.Inject
import kotlinx.coroutines.flow.count
import kotlinx.coroutines.flow.toList
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertDoesNotThrow
import org.junit.jupiter.api.assertThrows
import org.junit.jupiter.api.extension.RegisterExtension
import java.time.Duration
import java.time.Instant

internal class DataSeriesRepositoryIntegrationTest : AbstractPostgreSQLTest() {

    @field:RegisterExtension
    val testDispatcherProvider = TestDispatcherProvider()

    @Inject
    private lateinit var dataSeriesRepository: DataSeriesRepository

    @Inject
    private lateinit var tenantRepository: TenantRepositoryForTest

    @Inject
    private lateinit var userRepository: UserRepositoryForTest

    private lateinit var defaultTenant: TenantEntityForTest

    private val tenantPrototype = TenantEntityForTest(reference = "my-tenant")

    private val userPrototype = UserEntityForTest(username = "my-user")

    private val dataSeriesPrototype =
        DataSeriesEntity(
            reference = "my-series",
            tenantId = -1,
            creatorId = -1,
            displayName = "my-name",
            dataType = DataType.METERS,
            valueName = "my-value",
            color = "#FFFFFF",
            filters = setOf(DataSeriesFilterEntity("minionsCount", QueryClauseOperator.IS, "1000")),
            timeframeUnitMs = 10_000L,
            fieldName = "my-field",
            aggregationOperation = QueryAggregationOperator.AVERAGE,
            displayFormat = "#000.000",
            query = "This is the query",
            colorOpacity = 50
        )

    @BeforeEach
    fun setup() = testDispatcherProvider.run {
        tenantRepository.deleteAll()
        defaultTenant = tenantRepository.save(tenantPrototype.copy(reference = Defaults.TENANT))
    }

    @AfterEach
    fun tearDown() = testDispatcherProvider.run {
        dataSeriesRepository.deleteAll()
        userRepository.deleteAll()
    }

    @Test
    fun `should save a minimal data series`() = testDispatcherProvider.run {
        // given
        val tenant = tenantRepository.save(tenantPrototype.copy())
        val creator = userRepository.save(userPrototype.copy())
        val saved = dataSeriesRepository.save(
            DataSeriesEntity(
                reference = "my-series",
                tenantId = tenant.id,
                creatorId = creator.id,
                displayName = "my-name",
                dataType = DataType.METERS,
                valueName = "my-value",
            )
        )

        // when
        val fetched = dataSeriesRepository.findById(saved.id)

        // then
        assertThat(fetched).isNotNull().all {
            prop(DataSeriesEntity::id).isEqualTo(saved.id)
            prop(DataSeriesEntity::reference).isEqualTo("my-series")
            prop(DataSeriesEntity::tenantId).isEqualTo(tenant.id)
            prop(DataSeriesEntity::creatorId).isEqualTo(creator.id)
            prop(DataSeriesEntity::displayName).isEqualTo("my-name")
            prop(DataSeriesEntity::dataType).isEqualTo(DataType.METERS)
            prop(DataSeriesEntity::filters).isEmpty()
            prop(DataSeriesEntity::color).isNull()
            prop(DataSeriesEntity::fieldName).isNull()
            prop(DataSeriesEntity::aggregationOperation).isNull()
            prop(DataSeriesEntity::timeframeUnitMs).isNull()
            prop(DataSeriesEntity::displayFormat).isNull()
            prop(DataSeriesEntity::query).isNull()
            prop(DataSeriesEntity::colorOpacity).isNull()
        }

        // when searching a data series with same name but other ID
        var existsWithSameNameAndOtherId =
            dataSeriesRepository.existsByTenantReferenceAndDisplayNameAndIdNot(tenant.reference, "my-name", saved.id)

        // then
        assertThat(existsWithSameNameAndOtherId).isFalse()

        // when searching a data series with other name and other ID
        existsWithSameNameAndOtherId = dataSeriesRepository.existsByTenantReferenceAndDisplayNameAndIdNot(
            tenant.reference,
            "my-other-name",
            saved.id
        )

        // then
        assertThat(existsWithSameNameAndOtherId).isFalse()

        // when searching a data series with same name and any ID
        existsWithSameNameAndOtherId =
            dataSeriesRepository.existsByTenantReferenceAndDisplayNameAndIdNot(tenant.reference, "my-name")

        // then
        assertThat(existsWithSameNameAndOtherId).isTrue()
    }

    @Test
    fun `should not save two data-series with same name in the tenant`() = testDispatcherProvider.run {
        // given
        val tenant = tenantRepository.save(tenantPrototype.copy())
        val creator = userRepository.save(userPrototype.copy())
        dataSeriesRepository.save(
            DataSeriesEntity(
                reference = "my-series",
                tenantId = tenant.id,
                creatorId = creator.id,
                displayName = "my-name",
                dataType = DataType.METERS,
                valueName = "my-value",
            )
        )

        // when
        assertThrows<DataAccessException> {
            dataSeriesRepository.save(
                DataSeriesEntity(
                    reference = "other-series",
                    tenantId = tenant.id,
                    creatorId = creator.id,
                    displayName = "my-name",
                    dataType = DataType.METERS,
                    valueName = "my-value",
                )
            )
        }

        // then
        assertThat(dataSeriesRepository.findAll().count()).isEqualTo(1)
    }

    @Test
    fun `should not save two data-series with same reference in the tenant`() = testDispatcherProvider.run {
        // given
        val tenant = tenantRepository.save(tenantPrototype.copy())
        val creator = userRepository.save(userPrototype.copy())
        dataSeriesRepository.save(
            DataSeriesEntity(
                reference = "my-series",
                tenantId = tenant.id,
                creatorId = creator.id,
                displayName = "my-name",
                dataType = DataType.METERS,
                valueName = "my-value",
            )
        )

        // when
        assertThrows<DataAccessException> {
            dataSeriesRepository.save(
                DataSeriesEntity(
                    reference = "my-series",
                    tenantId = tenant.id,
                    creatorId = creator.id,
                    displayName = "other-name",
                    dataType = DataType.METERS,
                    valueName = "my-value",
                )
            )
        }

        // then
        assertThat(dataSeriesRepository.findAll().count()).isEqualTo(1)
    }

    @Test
    fun `should save two data-series with same reference and name in different tenants`() = testDispatcherProvider.run {
        // given
        val tenant1 = tenantRepository.save(tenantPrototype.copy())
        val tenant2 = tenantRepository.save(tenantPrototype.copy(reference = "other-tenant"))
        val creator = userRepository.save(userPrototype.copy())
        dataSeriesRepository.save(
            DataSeriesEntity(
                reference = "my-series",
                tenantId = tenant1.id,
                creatorId = creator.id,
                displayName = "my-name",
                dataType = DataType.METERS,
                valueName = "my-value",
            )
        )

        // when
        assertDoesNotThrow {
            dataSeriesRepository.save(
                DataSeriesEntity(
                    reference = "my-series",
                    tenantId = tenant2.id,
                    creatorId = creator.id,
                    displayName = "my-name",
                    dataType = DataType.METERS,
                    valueName = "my-value",
                )
            )
        }

        // then
        assertThat(dataSeriesRepository.findAll().count()).isEqualTo(2)
    }

    @Test
    fun `should save then update and fetch by reference and tenant`() = testDispatcherProvider.run {
        // given
        val tenant = tenantRepository.save(tenantPrototype.copy())
        val creator = userRepository.save(userPrototype.copy())
        val saved = dataSeriesRepository.save(dataSeriesPrototype.copy(tenantId = tenant.id, creatorId = creator.id))

        // when
        var fetched = dataSeriesRepository.findById(saved.id)

        // then
        assertThat(fetched).isNotNull().all {
            prop(DataSeriesEntity::id).isEqualTo(saved.id)
            prop(DataSeriesEntity::reference).isEqualTo("my-series")
            prop(DataSeriesEntity::tenantId).isEqualTo(tenant.id)
            prop(DataSeriesEntity::creatorId).isEqualTo(creator.id)
            prop(DataSeriesEntity::displayName).isEqualTo("my-name")
            prop(DataSeriesEntity::dataType).isEqualTo(DataType.METERS)
            prop(DataSeriesEntity::filters).containsOnly(
                DataSeriesFilterEntity(
                    "minionsCount",
                    QueryClauseOperator.IS,
                    "1000"
                )
            )
            prop(DataSeriesEntity::color).isEqualTo("#FFFFFF")
            prop(DataSeriesEntity::fieldName).isEqualTo("my-field")
            prop(DataSeriesEntity::aggregationOperation).isEqualTo(QueryAggregationOperator.AVERAGE)
            prop(DataSeriesEntity::timeframeUnitMs).isEqualTo(10_000L)
            prop(DataSeriesEntity::displayFormat).isEqualTo("#000.000")
            prop(DataSeriesEntity::query).isEqualTo("This is the query")
            prop(DataSeriesEntity::colorOpacity).isEqualTo(50)
        }

        // when
        val updated = fetched!!.copy(
            displayName = "my other name",
            color = "#000000",
            filters = setOf(DataSeriesFilterEntity("campaign", QueryClauseOperator.IS_NOT, "AAA")),
            timeframeUnitMs = Duration.ofMinutes(4).toMillis(),
            fieldName = "my-other-field",
            aggregationOperation = QueryAggregationOperator.MAX,
            displayFormat = "##0.0",
            query = "This is the other query",
            colorOpacity = 75
        )
        val beforeUpdate = Instant.now()
        dataSeriesRepository.update(updated)
        fetched = dataSeriesRepository.findByTenantAndReference(tenant = "my-tenant", reference = "my-series")

        // then
        assertThat(fetched).isNotNull().all {
            prop(DataSeriesEntity::reference).isEqualTo("my-series")
            prop(DataSeriesEntity::version).isGreaterThanOrEqualTo(beforeUpdate)
            prop(DataSeriesEntity::tenantId).isEqualTo(tenant.id)
            prop(DataSeriesEntity::creatorId).isEqualTo(creator.id)
            prop(DataSeriesEntity::displayName).isEqualTo("my other name")
            prop(DataSeriesEntity::dataType).isEqualTo(DataType.METERS)
            prop(DataSeriesEntity::filters).containsOnly(
                DataSeriesFilterEntity(
                    "campaign",
                    QueryClauseOperator.IS_NOT,
                    "AAA"
                )
            )
            prop(DataSeriesEntity::color).isEqualTo("#000000")
            prop(DataSeriesEntity::fieldName).isEqualTo("my-other-field")
            prop(DataSeriesEntity::aggregationOperation).isEqualTo(QueryAggregationOperator.MAX)
            prop(DataSeriesEntity::timeframeUnitMs).isEqualTo(240_000L)
            prop(DataSeriesEntity::displayFormat).isEqualTo("##0.0")
            prop(DataSeriesEntity::query).isEqualTo("This is the other query")
            prop(DataSeriesEntity::colorOpacity).isEqualTo(75)
        }
    }

    @Test
    fun `should fetch minionscount series by its tenant or the default tenant`() = testDispatcherProvider.run {
        // given
        val tenant = tenantRepository.save(tenantPrototype.copy())
        val creator = userRepository.save(userPrototype.copy())
        val saved = dataSeriesRepository.save(dataSeriesPrototype.copy(tenantId = tenant.id, creatorId = creator.id, reference = "minions.count"))

        // when
        var fetched = dataSeriesRepository.findByTenantOrDefaultTenantAndReference(tenant.reference, "minions.count")

        // then
        assertThat(fetched).isNotNull().all {
            prop(DataSeriesEntity::id).isEqualTo(saved.id)
            prop(DataSeriesEntity::reference).isEqualTo("minions.count")
            prop(DataSeriesEntity::tenantId).isEqualTo(tenant.id)
            prop(DataSeriesEntity::creatorId).isEqualTo(creator.id)
            prop(DataSeriesEntity::displayName).isEqualTo("my-name")
            prop(DataSeriesEntity::dataType).isEqualTo(DataType.METERS)
            prop(DataSeriesEntity::filters).containsOnly(
                DataSeriesFilterEntity(
                    "minionsCount",
                    QueryClauseOperator.IS,
                    "1000"
                )
            )
            prop(DataSeriesEntity::color).isEqualTo("#FFFFFF")
            prop(DataSeriesEntity::fieldName).isEqualTo("my-field")
            prop(DataSeriesEntity::aggregationOperation).isEqualTo(QueryAggregationOperator.AVERAGE)
            prop(DataSeriesEntity::timeframeUnitMs).isEqualTo(10_000L)
            prop(DataSeriesEntity::displayFormat).isEqualTo("#000.000")
            prop(DataSeriesEntity::query).isEqualTo("This is the query")
            prop(DataSeriesEntity::colorOpacity).isEqualTo(50)
        }

        // when
        val updated = fetched!!.copy(
            displayName = "my other name",
            color = "#000000",
            filters = setOf(DataSeriesFilterEntity("campaign", QueryClauseOperator.IS_NOT, "AAA")),
            timeframeUnitMs = Duration.ofMinutes(4).toMillis(),
            fieldName = "my-other-field",
            aggregationOperation = QueryAggregationOperator.MAX,
            displayFormat = "##0.0",
            query = "This is the other query",
            colorOpacity = 75,
            tenantId = defaultTenant.id
        )
        val beforeUpdate = Instant.now()
        dataSeriesRepository.update(updated)

        fetched = dataSeriesRepository.findByTenantOrDefaultTenantAndReference(tenant = "my-tenant", reference = "minions.count")

        // then
        assertThat(fetched).isNotNull().all {
            prop(DataSeriesEntity::reference).isEqualTo("minions.count")
            prop(DataSeriesEntity::version).isGreaterThanOrEqualTo(beforeUpdate)
            prop(DataSeriesEntity::tenantId).isEqualTo(defaultTenant.id)
            prop(DataSeriesEntity::creatorId).isEqualTo(creator.id)
            prop(DataSeriesEntity::displayName).isEqualTo("my other name")
            prop(DataSeriesEntity::dataType).isEqualTo(DataType.METERS)
            prop(DataSeriesEntity::filters).containsOnly(
                DataSeriesFilterEntity(
                    "campaign",
                    QueryClauseOperator.IS_NOT,
                    "AAA"
                )
            )
            prop(DataSeriesEntity::color).isEqualTo("#000000")
            prop(DataSeriesEntity::fieldName).isEqualTo("my-other-field")
            prop(DataSeriesEntity::aggregationOperation).isEqualTo(QueryAggregationOperator.MAX)
            prop(DataSeriesEntity::timeframeUnitMs).isEqualTo(240_000L)
            prop(DataSeriesEntity::displayFormat).isEqualTo("##0.0")
            prop(DataSeriesEntity::query).isEqualTo("This is the other query")
            prop(DataSeriesEntity::colorOpacity).isEqualTo(75)
        }
    }

    @Test
    fun `should delete data series when the tenant is deleted`() = testDispatcherProvider.run {
        // given
        val tenant = tenantRepository.save(tenantPrototype.copy())
        val creator = userRepository.save(userPrototype.copy())
        dataSeriesRepository.save(dataSeriesPrototype.copy(tenantId = tenant.id, creatorId = creator.id))
        assertThat(dataSeriesRepository.findAll().count()).isEqualTo(1)

        // when
        tenantRepository.deleteById(tenant.id)

        // then
        assertThat(dataSeriesRepository.findAll().count()).isEqualTo(0)
    }

    @Test
    fun `should throw an error when delete data series when the creator is deleted`() = testDispatcherProvider.run {
        // given
        val tenant = tenantRepository.save(tenantPrototype.copy())
        val creator = userRepository.save(userPrototype.copy())
        dataSeriesRepository.save(dataSeriesPrototype.copy(tenantId = tenant.id, creatorId = creator.id))
        assertThat(dataSeriesRepository.findAll().count()).isEqualTo(1)

        // when
        assertThrows<DataAccessException> {
            userRepository.deleteById(creator.id)
        }

        // then
        assertThat(dataSeriesRepository.findAll().count()).isEqualTo(1)
    }

    @Test
    fun `should fetch all data series with the default search params`() = testDispatcherProvider.run {
        // given
        val tenant = tenantRepository.save(tenantPrototype.copy())
        val creator = userRepository.save(userPrototype.copy())
        val dataSeries =
            dataSeriesRepository.save(dataSeriesPrototype.copy(tenantId = tenant.id, creatorId = creator.id))
        assertThat(dataSeriesRepository.findAll().count()).isEqualTo(1)

        //when
        val dataSeriesEntities = dataSeriesRepository.searchDataSeries(
            tenant = tenant.reference,
            username = creator.username,
            pageable = Pageable.from(0, 1, Sort.of(Sort.Order("display_name")))
        ).content

        //then
        assertThat(dataSeriesEntities).all {
            hasSize(1)
            index(0).prop(DataSeriesEntity::id).isEqualTo(dataSeries.id)
        }
    }

    @Test
    fun `should fetch all data series sorted by a column of several joined tables ignoring the case`() = testDispatcherProvider.run {
        // given
        val tenant = tenantRepository.save(tenantPrototype.copy())
        val creator = userRepository.save(userPrototype.copy())
        listOf("b-series", "A-series", "C-series").forEach { name ->
            dataSeriesRepository.save(
                dataSeriesPrototype.copy(tenantId = tenant.id, creatorId = creator.id, displayName = name, reference = name)
            )
        }
        val sorting = SortingUtil.columnNames(
            SortingUtil.sort(DataSeriesEntity::class, "displayName:asc")!!, "data_series_entity_"
        )

        // when
        val dataSeries = dataSeriesRepository.searchDataSeries(
            tenant = tenant.reference,
            username = creator.username,
            pageable = Pageable.from(0, 3, sorting)
        )
        val filteredDataSeries = dataSeriesRepository.searchDataSeries(
            tenant = tenant.reference,
            username = creator.username,
            filters = listOf("%series%"),
            pageable = Pageable.from(0, 3, sorting)
        )

        // then
        val expectedNames = listOf("A-series", "b-series", "C-series")
        assertThat(dataSeries.content.map { it.displayName }).isEqualTo(expectedNames)
        assertThat(filteredDataSeries.content.map { it.displayName }).isEqualTo(expectedNames)
    }

    @Test
    fun `should fetch all data series and sort them by the specified sort param`() = testDispatcherProvider.run {
        // given
        val tenant = tenantRepository.save(tenantPrototype.copy())
        val creator = userRepository.save(userPrototype.copy())
        dataSeriesRepository.save(
            dataSeriesPrototype.copy(
                tenantId = tenant.id,
                creatorId = creator.id,
                color = "red"
            )
        )
        dataSeriesRepository.save(
            dataSeriesPrototype.copy(
                tenantId = tenant.id,
                creatorId = creator.id,
                color = "green",
                displayName = "my-display-name",
                reference = "my-series-2"
            )
        )
        assertThat(dataSeriesRepository.findAll().count()).isEqualTo(2)

        //when
        val dataSeriesEntities = dataSeriesRepository.searchDataSeries(
            tenant = tenant.reference,
            username = creator.username,
            pageable = Pageable.from(0, 2, Sort.of(Sort.Order("color")))
        )

        //then
        assertThat(dataSeriesEntities.content).all {
            hasSize(2)
            index(0).prop(DataSeriesEntity::color).isEqualTo("green")
            index(1).prop(DataSeriesEntity::color).isEqualTo("red")
        }
    }

    @Test
    fun `should return data series that belong to user alone or sharing mode is not none`() =
        testDispatcherProvider.run {
            // given
            val tenant = tenantRepository.save(tenantPrototype.copy())
            val creator = userRepository.save(userPrototype.copy())
            val anotherCreator = userRepository.save(userPrototype.copy(username = "another-user"))
            val dataSeries1 = dataSeriesRepository.save(
                dataSeriesPrototype.copy(
                    tenantId = tenant.id,
                    creatorId = creator.id,
                )
            )
            val dataSeriesWithNoSharingMode = dataSeriesRepository.save(
                dataSeriesPrototype.copy(
                    tenantId = tenant.id,
                    creatorId = anotherCreator.id,
                    reference = "my-series-2",
                    sharingMode = SharingMode.NONE,
                    displayName = "my-name-2",
                )
            )
            val dataSeriesWithWriteSharingMode = dataSeriesRepository.save(
                dataSeriesPrototype.copy(
                    tenantId = tenant.id,
                    creatorId = anotherCreator.id,
                    reference = "my-series-3",
                    sharingMode = SharingMode.WRITE,
                    displayName = "my-name-3"
                )
            )
            val dataSeriesWithReadSharingMode = dataSeriesRepository.save(
                dataSeriesPrototype.copy(
                    tenantId = tenant.id,
                    creatorId = anotherCreator.id,
                    reference = "my-series-4",
                    sharingMode = SharingMode.READONLY,
                    displayName = "my-name-4"
                )
            )
            assertThat(dataSeriesRepository.findAll().count()).isEqualTo(4)

            //when
            val dataSeriesEntities = dataSeriesRepository.searchDataSeries(
                tenant = tenant.reference,
                username = creator.username,
                pageable = Pageable.from(0, 3, Sort.of(Sort.Order("display_name")))
            ).content

            //then
            assertThat(dataSeriesEntities).all {
                hasSize(3)
                index(0).prop(DataSeriesEntity::id).isEqualTo(dataSeries1.id)
                index(1).prop(DataSeriesEntity::id).isEqualTo(dataSeriesWithWriteSharingMode.id)
                index(2).prop(DataSeriesEntity::id).isEqualTo(dataSeriesWithReadSharingMode.id)
            }
            assertThat(dataSeriesEntities).doesNotContain(dataSeriesWithNoSharingMode)
        }

    @Test
    fun `should fetch only data series belonging to only the specified tenant`() = testDispatcherProvider.run {
        // given
        val tenant = tenantRepository.save(tenantPrototype.copy())
        val otherTenant = tenantRepository.save(tenantPrototype.copy(reference = "other-tenant"))
        val creator = userRepository.save(userPrototype.copy())
        dataSeriesRepository.save(
            dataSeriesPrototype.copy(
                tenantId = tenant.id,
                creatorId = creator.id,
            )
        )
        val dataSeriesWithDefaultTenant = dataSeriesRepository.save(
            dataSeriesPrototype.copy(
                tenantId = otherTenant.id,
                creatorId = creator.id,
                displayName = "my-display-name",
                reference = "my-series-2"
            )
        )
        assertThat(dataSeriesRepository.findAll().count()).isEqualTo(2)

        //when
        val dataSeriesEntities = dataSeriesRepository.searchDataSeries(
            tenant = otherTenant.reference,
            username = creator.username,
            pageable = Pageable.from(0, 1, Sort.of(Sort.Order("display_name")))
        ).content

        //then
        assertThat(dataSeriesEntities).all {
            hasSize(1)
            index(0).prop(DataSeriesEntity::id).isEqualTo(dataSeriesWithDefaultTenant.id)
        }
    }

    @Test
    fun `should find all the data series with filter on fieldName`() = testDispatcherProvider.run {
        // given
        val tenant = tenantRepository.save(tenantPrototype.copy())
        val creator = userRepository.save(userPrototype.copy())
        val anotherCreator = userRepository.save(userPrototype.copy(username = "another-user"))

        dataSeriesRepository.save(
            dataSeriesPrototype.copy(
                tenantId = tenant.id,
                creatorId = creator.id,
                sharingMode = SharingMode.NONE
            )
        )
        val dataSeriesWithFieldName = dataSeriesRepository.save(
            dataSeriesPrototype.copy(
                tenantId = tenant.id,
                creatorId = anotherCreator.id,
                displayName = "my-display-name",
                reference = "my-series-2",
                fieldName = "field-1",
            )
        )
        assertThat(dataSeriesRepository.findAll().count()).isEqualTo(2)

        //when
        val dataSeriesEntities = dataSeriesRepository.searchDataSeries(
            tenant = tenant.reference,
            username = creator.username,
            filters = listOf("%I_l%1%"),
            pageable = Pageable.from(0, 2, Sort.of(Sort.Order("display_name")))
        ).content

        //then
        assertThat(dataSeriesEntities).all {
            hasSize(1)
            index(0).prop(DataSeriesEntity::id).isEqualTo(dataSeriesWithFieldName.id)
            index(0).prop(DataSeriesEntity::fieldName).isEqualTo(dataSeriesWithFieldName.fieldName)
        }
    }

    @Test
    fun `should find all the data series with filter on valueName`() = testDispatcherProvider.run {
        // given
        val tenant = tenantRepository.save(tenantPrototype.copy())
        val creator = userRepository.save(userPrototype.copy())
        val anotherCreator = userRepository.save(userPrototype.copy(username = "another-user"))

        dataSeriesRepository.save(
            dataSeriesPrototype.copy(
                tenantId = tenant.id,
                creatorId = creator.id,
                sharingMode = SharingMode.NONE
            )
        )
        val dataSeriesWithFieldName = dataSeriesRepository.save(
            dataSeriesPrototype.copy(
                tenantId = tenant.id,
                creatorId = anotherCreator.id,
                displayName = "my-display-name",
                reference = "my-series-2",
                valueName = "value-1",
            )
        )
        assertThat(dataSeriesRepository.findAll().count()).isEqualTo(2)

        //when
        val dataSeriesEntities = dataSeriesRepository.searchDataSeries(
            tenant = tenant.reference,
            username = creator.username,
            filters = listOf("%A_u%1%"),
            pageable = Pageable.from(0, 2, Sort.of(Sort.Order("display_name")))
        ).content

        //then
        assertThat(dataSeriesEntities).all {
            hasSize(1)
            index(0).prop(DataSeriesEntity::id).isEqualTo(dataSeriesWithFieldName.id)
            index(0).prop(DataSeriesEntity::fieldName).isEqualTo(dataSeriesWithFieldName.fieldName)
        }
    }

    @Test
    fun `should find all the data series with filter on data type`() = testDispatcherProvider.run {
        // given
        val tenant = tenantRepository.save(tenantPrototype.copy())
        val creator = userRepository.save(userPrototype.copy())
        val anotherCreator = userRepository.save(userPrototype.copy(username = "another-user"))

        dataSeriesRepository.save(
            dataSeriesPrototype.copy(
                tenantId = tenant.id,
                creatorId = creator.id,
                sharingMode = SharingMode.NONE
            )
        )
        val dataSeriesWithFieldName = dataSeriesRepository.save(
            dataSeriesPrototype.copy(
                tenantId = tenant.id,
                creatorId = anotherCreator.id,
                displayName = "my-display-name",
                reference = "my-series-2",
                dataType = DataType.EVENTS,
            )
        )
        assertThat(dataSeriesRepository.findAll().count()).isEqualTo(2)

        //when
        val dataSeriesEntities = dataSeriesRepository.searchDataSeries(
            tenant = tenant.reference,
            username = creator.username,
            filters = listOf("%even%"),
            pageable = Pageable.from(0, 2, Sort.of(Sort.Order("display_name")))
        ).content

        //then
        assertThat(dataSeriesEntities).all {
            hasSize(1)
            index(0).prop(DataSeriesEntity::id).isEqualTo(dataSeriesWithFieldName.id)
            index(0).prop(DataSeriesEntity::dataType).isEqualTo(dataSeriesWithFieldName.dataType)
        }
    }

    @Test
    fun `should find all the data series with filter on display name`() = testDispatcherProvider.run {
        // given
        val tenant = tenantRepository.save(tenantPrototype.copy())
        val creator = userRepository.save(userPrototype.copy())
        val anotherCreator = userRepository.save(userPrototype.copy(username = "another-user"))

        val dataSeries = dataSeriesRepository.save(
            dataSeriesPrototype.copy(
                tenantId = tenant.id,
                creatorId = creator.id,
                sharingMode = SharingMode.NONE
            )
        )
        dataSeriesRepository.save(
            dataSeriesPrototype.copy(
                tenantId = tenant.id,
                creatorId = anotherCreator.id,
                displayName = "my-display-name",
                reference = "my-series-2",
                dataType = DataType.EVENTS,
            )
        )
        assertThat(dataSeriesRepository.findAll().count()).isEqualTo(2)

        //when
        val dataSeriesEntities = dataSeriesRepository.searchDataSeries(
            tenant = tenant.reference,
            username = creator.username,
            filters = listOf("%my-naME%"),
            pageable = Pageable.from(0, 2, Sort.of(Sort.Order("display_name")))
        ).content

        //then
        assertThat(dataSeriesEntities).all {
            hasSize(1)
            index(0).prop(DataSeriesEntity::id).isEqualTo(dataSeries.id)
            index(0).prop(DataSeriesEntity::displayName).isEqualTo(dataSeries.displayName)
        }
    }

    @Test
    fun `should find all the data series with filter on user name`() = testDispatcherProvider.run {
        // given
        val tenant = tenantRepository.save(tenantPrototype.copy())
        val creator = userRepository.save(userPrototype.copy())
        val anotherCreator = userRepository.save(userPrototype.copy(username = "another-user"))

        dataSeriesRepository.save(
            dataSeriesPrototype.copy(
                tenantId = tenant.id,
                creatorId = creator.id,
                sharingMode = SharingMode.NONE
            )
        )
        val dataSeries = dataSeriesRepository.save(
            dataSeriesPrototype.copy(
                tenantId = tenant.id,
                creatorId = anotherCreator.id,
                displayName = "my-display-name",
                reference = "my-series-2",
            )
        )
        assertThat(dataSeriesRepository.findAll().count()).isEqualTo(2)

        //when
        val dataSeriesEntities = dataSeriesRepository.searchDataSeries(
            tenant = tenant.reference,
            username = creator.username,
            filters = listOf("%another%"),
            pageable = Pageable.from(0, 2, Sort.of(Sort.Order("display_name")))
        ).content

        //then
        assertThat(dataSeriesEntities).all {
            hasSize(1)
            index(0).prop(DataSeriesEntity::id).isEqualTo(dataSeries.id)
        }
    }

    @Test
    fun `should find all the data series with filter on creator display name`() = testDispatcherProvider.run {
        // given
        val tenant = tenantRepository.save(tenantPrototype.copy())
        val creator = userRepository.save(userPrototype.copy())
        val anotherCreator =
            userRepository.save(userPrototype.copy(username = "another-user", displayName = "unique-user"))

        dataSeriesRepository.save(
            dataSeriesPrototype.copy(
                tenantId = tenant.id,
                creatorId = creator.id,
            )
        )
        val dataSeries = dataSeriesRepository.save(
            dataSeriesPrototype.copy(
                tenantId = tenant.id,
                creatorId = anotherCreator.id,
                displayName = "my-display-name",
                reference = "my-series-2",
            )
        )
        assertThat(dataSeriesRepository.findAll().count()).isEqualTo(2)

        //when
        val dataSeriesEntities = dataSeriesRepository.searchDataSeries(
            tenant = tenant.reference,
            username = creator.username,
            filters = listOf("%unique%"),
            pageable = Pageable.from(0, 2, Sort.of(Sort.Order("display_name")))
        ).content

        //then
        assertThat(dataSeriesEntities).all {
            hasSize(1)
            index(0).prop(DataSeriesEntity::id).isEqualTo(dataSeries.id)
        }
    }

    @Test
    fun `should fetch nothing if filters don't match`() = testDispatcherProvider.run {
        // given
        val tenant = tenantRepository.save(tenantPrototype.copy())
        val creator = userRepository.save(userPrototype.copy())
        val anotherCreator = userRepository.save(userPrototype.copy(username = "another-user"))

        dataSeriesRepository.save(
            dataSeriesPrototype.copy(
                tenantId = tenant.id,
                creatorId = anotherCreator.id,
                sharingMode = SharingMode.READONLY
            )
        )
        dataSeriesRepository.save(
            dataSeriesPrototype.copy(
                tenantId = tenant.id,
                creatorId = anotherCreator.id,
                displayName = "my-display-name",
                reference = "my-series-2",
                sharingMode = SharingMode.NONE
            )
        )
        assertThat(dataSeriesRepository.findAll().count()).isEqualTo(2)

        //when
        val dataSeriesEntities = dataSeriesRepository.searchDataSeries(
            tenant = tenant.reference,
            username = creator.username,
            filters = listOf("%minionsCount%"),
            pageable = Pageable.from(0, 2, Sort.of(Sort.Order("display_name")))
        ).content

        //then
        assertThat(dataSeriesEntities).isEmpty()
    }

    @Test
    fun `should retrieve only the data series that match the given search criteria`() = testDispatcherProvider.run {
        // given
        val tenant = tenantRepository.save(tenantPrototype.copy())
        val creator = userRepository.save(userPrototype.copy())
        val anotherCreator = userRepository.save(userPrototype.copy(username = "another-user", displayName = "unique"))

        dataSeriesRepository.save(
            dataSeriesPrototype.copy(
                tenantId = tenant.id,
                creatorId = creator.id,
            )
        )

        val dataSeriesWithIdealUser = dataSeriesRepository.save(
            dataSeriesPrototype.copy(
                tenantId = tenant.id,
                creatorId = anotherCreator.id,
                reference = "my-series-2",
                fieldName = "field-7",
                sharingMode = SharingMode.WRITE,
                displayName = "my-display-name"
            )
        )
        val dataSeriesWithIdealField = dataSeriesRepository.save(
            dataSeriesPrototype.copy(
                tenantId = tenant.id,
                creatorId = creator.id,
                displayName = "ds-with-user",
                reference = "my-series-3",
                fieldName = "foo"
            )
        )
        assertThat(dataSeriesRepository.findAll().count()).isEqualTo(3)

        //when
        val dataSeriesEntities = dataSeriesRepository.searchDataSeries(
            tenant = tenant.reference,
            username = creator.username,
            filters = listOf("%foo%", "%uNIQ%"),
            pageable = Pageable.from(0, 2, Sort.of(Sort.Order("display_name")))
        ).content
        assertThat(dataSeriesEntities.size).isEqualTo(2)

        //then
        assertThat(dataSeriesEntities).all {
            hasSize(2)
            index(0).prop(DataSeriesEntity::id).isEqualTo(dataSeriesWithIdealField.id)
            index(0).prop(DataSeriesEntity::reference).isEqualTo(dataSeriesWithIdealField.reference)
            index(0).prop(DataSeriesEntity::creatorId).isEqualTo(dataSeriesWithIdealField.creatorId)
            index(0).prop(DataSeriesEntity::displayName).isEqualTo(dataSeriesWithIdealField.displayName)
            index(0).prop(DataSeriesEntity::tenantId).isEqualTo(dataSeriesWithIdealField.tenantId)
            index(1).prop(DataSeriesEntity::id).isEqualTo(dataSeriesWithIdealUser.id)
            index(1).prop(DataSeriesEntity::reference).isEqualTo(dataSeriesWithIdealUser.reference)
            index(1).prop(DataSeriesEntity::creatorId).isEqualTo(dataSeriesWithIdealUser.creatorId)
            index(1).prop(DataSeriesEntity::displayName).isEqualTo(dataSeriesWithIdealUser.displayName)
            index(1).prop(DataSeriesEntity::tenantId).isEqualTo(dataSeriesWithIdealUser.tenantId)
        }

        assertThat(dataSeriesEntities[1]).isNotNull().all {
            prop(DataSeriesEntity::id).isEqualTo(dataSeriesWithIdealUser.id)
            prop(DataSeriesEntity::reference).isEqualTo(dataSeriesWithIdealUser.reference)
            prop(DataSeriesEntity::creatorId).isEqualTo(dataSeriesWithIdealUser.creatorId)
            prop(DataSeriesEntity::displayName).isEqualTo(dataSeriesWithIdealUser.displayName)
            prop(DataSeriesEntity::tenantId).isEqualTo(dataSeriesWithIdealUser.tenantId)
        }
    }

    @Test
    fun `should fetch the requested dataSeries including the default`() = testDispatcherProvider.run {
        //given
        val tenant = tenantRepository.save(tenantPrototype)
        val creator = userRepository.save(userPrototype)
        val defaultCreator = userRepository.save(
            userPrototype.copy(
                username = "default-user",
                displayName = "Default test user for test"
            )
        )
        val randomCreator = userRepository.save(
            userPrototype.copy(
                username = "random-user",
                displayName = "random test user for test"
            )
        )
        val randomTenant =
            tenantRepository.save(tenantPrototype.copy(reference = "random_tenant"))
        val redDataSeries = dataSeriesRepository.save(
            dataSeriesPrototype.copy(
                tenantId = tenant.id,
                creatorId = creator.id,
                color = "red",
                sharingMode = SharingMode.WRITE
            )
        )
        val defaultDataSeries = dataSeriesRepository.save(
            dataSeriesPrototype.copy(
                tenantId = defaultTenant.id,
                creatorId = defaultCreator.id,
                color = "purple",
                displayName = "my-default-name",
                reference = "my-series-2",
                sharingMode = SharingMode.WRITE
            )
        )
        val series3 = dataSeriesRepository.save(
            dataSeriesPrototype.copy(
                tenantId = tenant.id,
                creatorId = creator.id,
                color = "green",
                displayName = "my-green-name",
                reference = "my-series-3",
                sharingMode = SharingMode.NONE
            )
        )
        dataSeriesRepository.save(
            dataSeriesPrototype.copy(
                tenantId = randomTenant.id,
                creatorId = randomCreator.id,
                color = "blue",
                displayName = "my-blue-name",
                reference = "my-series-4",
                sharingMode = SharingMode.READONLY
            )
        )
        dataSeriesRepository.save(
            dataSeriesPrototype.copy(
                tenantId = tenant.id,
                creatorId = creator.id,
                color = "brown",
                displayName = "my-brown-name",
                reference = "my-series-5",
                sharingMode = SharingMode.NONE
            )
        )
        val series6 = dataSeriesRepository.save(
            dataSeriesPrototype.copy(
                tenantId = tenant.id,
                creatorId = creator.id,
                color = "yellow",
                displayName = "my-yellow-name",
                reference = "my-series-6",
                sharingMode = SharingMode.WRITE
            )
        )

        //when
        val found = dataSeriesRepository.findAllByTenantAndReferences(
            tenant.reference,
            listOf("my-series", "my-series-2", "my-series-3", "my-series-4", "my-series-6")
        ).sortedBy { it.id }

        //then
        assertThat(found).all {
            hasSize(4)
            index(0).prop(DataSeriesEntity::id).isEqualTo(redDataSeries.id)
            index(0).prop(DataSeriesEntity::creatorId).isEqualTo(redDataSeries.creatorId)
            index(0).prop(DataSeriesEntity::sharingMode).isEqualTo(redDataSeries.sharingMode)
            index(1).prop(DataSeriesEntity::id).isEqualTo(defaultDataSeries.id)
            index(1).prop(DataSeriesEntity::reference).isEqualTo(defaultDataSeries.reference)
            index(1).prop(DataSeriesEntity::creatorId).isEqualTo(-1)
            index(1).prop(DataSeriesEntity::tenantId).isEqualTo(defaultTenant.id)
            index(1).prop(DataSeriesEntity::sharingMode).isEqualTo(SharingMode.READONLY)
            index(2).prop(DataSeriesEntity::id).isEqualTo(series3.id)
            index(2).prop(DataSeriesEntity::creatorId).isEqualTo(series3.creatorId)
            index(2).prop(DataSeriesEntity::sharingMode).isEqualTo(series3.sharingMode)
            index(3).prop(DataSeriesEntity::id).isEqualTo(series6.id)
            index(3).prop(DataSeriesEntity::creatorId).isEqualTo(series6.creatorId)
            index(3).prop(DataSeriesEntity::sharingMode).isEqualTo(series6.sharingMode)
        }
    }

    @Test
    fun `should retrieve all the data series including the default ones if it matches the given search criteria`() =
        testDispatcherProvider.run {
            // given
            val tenant = tenantRepository.save(tenantPrototype.copy())
            val creator = userRepository.save(userPrototype.copy())
            val anotherCreator =
                userRepository.save(userPrototype.copy(username = "another-user", displayName = "unique"))
            val defaultCreator = userRepository.save(
                userPrototype.copy(
                    username = "default-user",
                    displayName = "Default test user for test"
                )
            )
            dataSeriesRepository.save(
                dataSeriesPrototype.copy(
                    tenantId = tenant.id,
                    creatorId = creator.id,
                )
            )
            val dataSeriesWithIdealUser = dataSeriesRepository.save(
                dataSeriesPrototype.copy(
                    tenantId = tenant.id,
                    creatorId = anotherCreator.id,
                    reference = "my-series-2",
                    fieldName = "field-7",
                    sharingMode = SharingMode.WRITE,
                    displayName = "my-display-name"
                )
            )
            val dataSeriesWithIdealField = dataSeriesRepository.save(
                dataSeriesPrototype.copy(
                    tenantId = tenant.id,
                    creatorId = creator.id,
                    displayName = "ds-with-user",
                    reference = "my-series-3",
                    fieldName = "foo"
                )
            )
            val defaultDataSeries = dataSeriesRepository.save(
                dataSeriesPrototype.copy(
                    tenantId = defaultTenant.id,
                    creatorId = defaultCreator.id,
                    color = "purple",
                    displayName = "default-purple",
                    reference = "my-series-5",
                    sharingMode = SharingMode.WRITE
                )
            )
            assertThat(dataSeriesRepository.findAll().count()).isEqualTo(4)

            //when
            val dataSeriesEntities = dataSeriesRepository.searchDataSeries(
                tenant = tenant.reference,
                username = creator.username,
                filters = listOf("%foo%", "%uNIQ%", "%DEfAu%"),
                pageable = Pageable.from(0, 3, Sort.of(Sort.Order("display_name")))
            ).content
            assertThat(dataSeriesEntities.size).isEqualTo(3)
            assertThat(dataSeriesEntities.contains(defaultDataSeries))
            //then
            assertThat(dataSeriesEntities).all {
                hasSize(3)
                index(0).prop(DataSeriesEntity::id).isEqualTo(defaultDataSeries.id)
                index(0).prop(DataSeriesEntity::tenantId).isEqualTo(defaultTenant.id)
                index(0).prop(DataSeriesEntity::creatorId).isEqualTo(-1)
                index(0).prop(DataSeriesEntity::sharingMode).isEqualTo(SharingMode.READONLY)
                index(1).prop(DataSeriesEntity::id).isEqualTo(dataSeriesWithIdealField.id)
                index(1).prop(DataSeriesEntity::creatorId).isEqualTo(dataSeriesWithIdealField.creatorId)
                index(1).prop(DataSeriesEntity::sharingMode).isEqualTo(dataSeriesWithIdealField.sharingMode)
                index(2).prop(DataSeriesEntity::id).isEqualTo(dataSeriesWithIdealUser.id)
                index(2).prop(DataSeriesEntity::creatorId).isEqualTo(dataSeriesWithIdealUser.creatorId)
                index(2).prop(DataSeriesEntity::sharingMode).isEqualTo(dataSeriesWithIdealUser.sharingMode)
            }
        }

    @Test
    fun `should retrieve all the data series including the default one when no search filter is passed in`() =
        testDispatcherProvider.run {
            // given
            val tenant = tenantRepository.save(tenantPrototype.copy())
            val creator = userRepository.save(userPrototype.copy())
            val anotherCreator =
                userRepository.save(userPrototype.copy(username = "another-user", displayName = "unique"))
            val defaultCreator = userRepository.save(
                userPrototype.copy(
                    username = "default-user",
                    displayName = "Default test user for test"
                )
            )
            dataSeriesRepository.save(
                dataSeriesPrototype.copy(
                    tenantId = tenant.id,
                    creatorId = creator.id,
                )
            )
            val dataSeriesWithIdealUser = dataSeriesRepository.save(
                dataSeriesPrototype.copy(
                    tenantId = tenant.id,
                    creatorId = anotherCreator.id,
                    reference = "my-series-2",
                    fieldName = "field-7",
                    sharingMode = SharingMode.WRITE,
                    displayName = "my-display-name"
                )
            )
            val dataSeriesWithIdealField = dataSeriesRepository.save(
                dataSeriesPrototype.copy(
                    tenantId = tenant.id,
                    creatorId = creator.id,
                    displayName = "ds-with-user",
                    reference = "my-series-3",
                    fieldName = "foo"
                )
            )
            val defaultDataSeries = dataSeriesRepository.save(
                dataSeriesPrototype.copy(
                    tenantId = defaultTenant.id,
                    creatorId = defaultCreator.id,
                    color = "purple",
                    displayName = "default-purple",
                    reference = "my-series-5",
                    sharingMode = SharingMode.WRITE
                )
            )
            assertThat(dataSeriesRepository.findAll().count()).isEqualTo(4)

            //when
            val dataSeriesEntities = dataSeriesRepository.searchDataSeries(
                tenant = tenant.reference,
                username = creator.username,
                pageable = Pageable.from(0, 3, Sort.of(Sort.Order("display_name")))
            ).content
            assertThat(dataSeriesEntities.size).isEqualTo(3)
            assertThat(dataSeriesEntities.contains(defaultDataSeries))

            //then
            assertThat(dataSeriesEntities).all {
                hasSize(3)
                index(0).prop(DataSeriesEntity::id).isEqualTo(defaultDataSeries.id)
                index(0).prop(DataSeriesEntity::tenantId).isEqualTo(defaultTenant.id)
                index(0).prop(DataSeriesEntity::creatorId).isEqualTo(-1)
                index(0).prop(DataSeriesEntity::sharingMode).isEqualTo(SharingMode.READONLY)
                index(1).prop(DataSeriesEntity::id).isEqualTo(dataSeriesWithIdealField.id)
                index(1).prop(DataSeriesEntity::creatorId).isEqualTo(dataSeriesWithIdealField.creatorId)
                index(1).prop(DataSeriesEntity::sharingMode).isEqualTo(dataSeriesWithIdealField.sharingMode)
                index(2).prop(DataSeriesEntity::id).isEqualTo(dataSeriesWithIdealUser.id)
                index(2).prop(DataSeriesEntity::creatorId).isEqualTo(dataSeriesWithIdealUser.creatorId)
                index(2).prop(DataSeriesEntity::sharingMode).isEqualTo(dataSeriesWithIdealUser.sharingMode)
            }
        }

    @Test
    fun `should not retrieve the default data series if it doesn't match the given search criteria`() =
        testDispatcherProvider.run {
            // given
            val tenant = tenantRepository.save(tenantPrototype.copy())
            val creator = userRepository.save(userPrototype.copy())
            val anotherCreator =
                userRepository.save(userPrototype.copy(username = "another-user", displayName = "unique"))
            val defaultCreator = userRepository.save(
                userPrototype.copy(
                    username = "series-2-user",
                    displayName = "Test for user"
                )
            )
            dataSeriesRepository.save(
                dataSeriesPrototype.copy(
                    tenantId = tenant.id,
                    creatorId = creator.id,
                )
            )
            dataSeriesRepository.save(
                dataSeriesPrototype.copy(
                    tenantId = tenant.id,
                    creatorId = anotherCreator.id,
                    reference = "my-series-2",
                    fieldName = "field-7",
                    sharingMode = SharingMode.WRITE,
                    displayName = "my-display-name"
                )
            )
            dataSeriesRepository.save(
                dataSeriesPrototype.copy(
                    tenantId = tenant.id,
                    creatorId = creator.id,
                    displayName = "ds-with-user",
                    reference = "my-series-3",
                    fieldName = "foo"
                )
            )
            val defaultDataSeries = dataSeriesRepository.save(
                dataSeriesPrototype.copy(
                    tenantId = defaultTenant.id,
                    creatorId = defaultCreator.id,
                    color = "purple",
                    displayName = "purple-series",
                    reference = "my-series-5",
                    sharingMode = SharingMode.WRITE
                )
            )
            assertThat(dataSeriesRepository.findAll().count()).isEqualTo(4)

            //when
            val dataSeriesEntities = dataSeriesRepository.searchDataSeries(
                tenant = tenant.reference,
                username = creator.username,
                filters = listOf("%foo%", "%uNIQ%", "%DEfAu%"),
                pageable = Pageable.from(0, 3, Sort.of(Sort.Order("display_name")))
            ).content
            assertThat(dataSeriesEntities.size).isEqualTo(2)
            assertThat(dataSeriesEntities).doesNotContain(defaultDataSeries)
        }

    @Test
    fun `should return a paginated list of all the data series`() =
        testDispatcherProvider.run {
            // given
            val tenant = tenantRepository.save(tenantPrototype.copy())
            val creator = userRepository.save(userPrototype.copy())
            val dataSeries1 = dataSeriesRepository.save(
                dataSeriesPrototype.copy(
                    tenantId = tenant.id,
                    creatorId = creator.id,
                )
            )
            val dataSeries2 = dataSeriesRepository.save(
                dataSeriesPrototype.copy(
                    tenantId = tenant.id,
                    creatorId = creator.id,
                    reference = "my-series-2",
                    fieldName = "field-7",
                    sharingMode = SharingMode.WRITE,
                    displayName = "my-display-name"
                )
            )
            val dataSeries3 = dataSeriesRepository.save(
                dataSeriesPrototype.copy(
                    tenantId = tenant.id,
                    creatorId = creator.id,
                    displayName = "ds-with-user",
                    reference = "my-series-3",
                    fieldName = "foo"
                )
            )
            assertThat(dataSeriesRepository.findAll().count()).isEqualTo(3)
            val pageable = Pageable.from(0, 2)

            //when
            val dataSeriesEntities = dataSeriesRepository.findAll(pageable)

            //then
            assertThat(dataSeriesEntities.size).isEqualTo(2)
            assertThat(dataSeriesEntities.totalPages).isEqualTo(2)
            assertThat(dataSeriesEntities.pageNumber).isEqualTo(0)
            assertThat(dataSeriesEntities.totalSize).isEqualTo(3)
            assertThat(dataSeriesEntities.content).all {
                hasSize(2)
                index(0).prop(DataSeriesEntity::id).isEqualTo(dataSeries1.id)
                index(0).prop(DataSeriesEntity::tenantId).isEqualTo(dataSeries1.tenantId)
                index(0).prop(DataSeriesEntity::creatorId).isEqualTo(dataSeries1.creatorId)
                index(0).prop(DataSeriesEntity::sharingMode).isEqualTo(SharingMode.READONLY)
                index(1).prop(DataSeriesEntity::id).isEqualTo(dataSeries2.id)
                index(1).prop(DataSeriesEntity::tenantId).isEqualTo(dataSeries2.tenantId)
                index(1).prop(DataSeriesEntity::creatorId).isEqualTo(dataSeries2.creatorId)
                index(1).prop(DataSeriesEntity::sharingMode).isEqualTo(dataSeries2.sharingMode)
            }
            val nextPageable = dataSeriesEntities.nextPageable()
            val nextPageDataSeries = dataSeriesRepository.findAll(nextPageable)
            assertThat(nextPageDataSeries.size).isEqualTo(2)
            assertThat(nextPageDataSeries.pageNumber).isEqualTo(1)
            assertThat(nextPageDataSeries.content).all {
                hasSize(1)
                index(0).prop(DataSeriesEntity::id).isEqualTo(dataSeries3.id)
                index(0).prop(DataSeriesEntity::tenantId).isEqualTo(dataSeries3.tenantId)
                index(0).prop(DataSeriesEntity::creatorId).isEqualTo(dataSeries3.creatorId)
                index(0).prop(DataSeriesEntity::sharingMode).isEqualTo(dataSeries3.sharingMode)
            }
        }

    @Test
    fun `should return a paginated list of all the data series grouped by their tenant ids`() =
        testDispatcherProvider.run {
            // given
            val tenant = tenantRepository.save(tenantPrototype.copy())
            val tenant2 = tenantRepository.save(tenantPrototype.copy(reference = "ten-2"))
            val creator = userRepository.save(userPrototype.copy())
            val dataSeries1 = dataSeriesRepository.save(
                dataSeriesPrototype.copy(
                    tenantId = tenant.id,
                    creatorId = creator.id,
                )
            )
            val dataSeries2 = dataSeriesRepository.save(
                dataSeriesPrototype.copy(
                    tenantId = tenant2.id,
                    creatorId = creator.id,
                    reference = "my-series-2",
                    fieldName = "field-7",
                    sharingMode = SharingMode.WRITE,
                    displayName = "my-display-name"
                )
            )
            val dataSeries3 = dataSeriesRepository.save(
                dataSeriesPrototype.copy(
                    tenantId = tenant.id,
                    creatorId = creator.id,
                    displayName = "ds-with-user",
                    reference = "my-series-3",
                    fieldName = "foo"
                )
            )
            assertThat(dataSeriesRepository.findAll().count()).isEqualTo(3)
            val pageable = Pageable.from(0, 2)

            //when
            val dataSeriesEntities = dataSeriesRepository.findAll(pageable)

            //then
            assertThat(dataSeriesEntities.size).isEqualTo(2)
            assertThat(dataSeriesEntities.totalPages).isEqualTo(2)
            assertThat(dataSeriesEntities.pageNumber).isEqualTo(0)
            assertThat(dataSeriesEntities.totalSize).isEqualTo(3)
            assertThat(dataSeriesEntities.content).all {
                hasSize(2)
                index(0).prop(DataSeriesEntity::id).isEqualTo(dataSeries1.id)
                index(0).prop(DataSeriesEntity::tenantId).isEqualTo(dataSeries1.tenantId)
                index(0).prop(DataSeriesEntity::creatorId).isEqualTo(dataSeries1.creatorId)
                index(0).prop(DataSeriesEntity::sharingMode).isEqualTo(SharingMode.READONLY)
                index(1).prop(DataSeriesEntity::id).isEqualTo(dataSeries3.id)
                index(1).prop(DataSeriesEntity::tenantId).isEqualTo(dataSeries3.tenantId)
                index(1).prop(DataSeriesEntity::creatorId).isEqualTo(dataSeries3.creatorId)
                index(1).prop(DataSeriesEntity::sharingMode).isEqualTo(dataSeries3.sharingMode)
            }
            val nextPageable = dataSeriesEntities.nextPageable()
            val nextPageDataSeries = dataSeriesRepository.findAll(nextPageable)
            assertThat(nextPageDataSeries.size).isEqualTo(2)
            assertThat(nextPageDataSeries.pageNumber).isEqualTo(1)
            assertThat(nextPageDataSeries.content).all {
                hasSize(1)
                index(0).prop(DataSeriesEntity::id).isEqualTo(dataSeries2.id)
                index(0).prop(DataSeriesEntity::tenantId).isEqualTo(dataSeries2.tenantId)
                index(0).prop(DataSeriesEntity::creatorId).isEqualTo(dataSeries2.creatorId)
                index(0).prop(DataSeriesEntity::sharingMode).isEqualTo(dataSeries2.sharingMode)
            }
        }

    @Test
    fun `should return only the data series for tenant with a not-none sharing mode`() =
        testDispatcherProvider.run {
            // given
            val tenant = tenantRepository.save(tenantPrototype.copy())
            val tenant2 = tenantRepository.save(tenantPrototype.copy(reference = "second-tenant"))
            val creator = userRepository.save(userPrototype.copy())
            val anotherCreator = userRepository.save(userPrototype.copy(username = "another-user"))
            val dataSeries1 = dataSeriesRepository.save(
                dataSeriesPrototype.copy(
                    tenantId = tenant.id,
                    creatorId = creator.id,
                    sharingMode = SharingMode.WRITE
                )
            )
            val dataSeries2 = dataSeriesRepository.save(
                dataSeriesPrototype.copy(
                    tenantId = tenant.id,
                    creatorId = anotherCreator.id,
                    reference = "my-series-2",
                    sharingMode = SharingMode.WRITE,
                    displayName = "my-name-2",
                )
            )
            val dataSeries3 = dataSeriesRepository.save(
                dataSeriesPrototype.copy(
                    tenantId = tenant2.id,
                    creatorId = anotherCreator.id,
                    reference = "my-series-3",
                    sharingMode = SharingMode.WRITE,
                    displayName = "my-name-3"
                )
            )
            val dataSeries4 = dataSeriesRepository.save(
                dataSeriesPrototype.copy(
                    tenantId = tenant2.id,
                    creatorId = anotherCreator.id,
                    reference = "my-series-4",
                    sharingMode = SharingMode.READONLY,
                    displayName = "my-name-4"
                )
            )
            val dataSeries5 = dataSeriesRepository.save(
                dataSeriesPrototype.copy(
                    tenantId = tenant2.id,
                    creatorId = creator.id,
                    reference = "my-series-5",
                    sharingMode = SharingMode.NONE,
                    displayName = "my-name-5"
                )
            )
            val dataSeries6 = dataSeriesRepository.save(
                dataSeriesPrototype.copy(
                    tenantId = tenant2.id,
                    creatorId = anotherCreator.id,
                    reference = "my-series-6",
                    sharingMode = SharingMode.NONE,
                    displayName = "my-name-6"
                )
            )
            assertThat(dataSeriesRepository.findAll().count()).isEqualTo(6)

            //when
            val dataSeriesEntities = dataSeriesRepository.searchDataSeries(
                tenant = tenant2.reference,
                username = creator.username,
                pageable = Pageable.from(0, 3, Sort.of(Sort.Order("display_name")))
            ).content

            //then
            assertThat(dataSeriesEntities).all {
                hasSize(3)
                index(0).prop(DataSeriesEntity::id).isEqualTo(dataSeries3.id)
                index(1).prop(DataSeriesEntity::id).isEqualTo(dataSeries4.id)
                index(2).prop(DataSeriesEntity::id).isEqualTo(dataSeries5.id)
            }
            assertThat(dataSeriesEntities).doesNotContain(dataSeries1)
            assertThat(dataSeriesEntities).doesNotContain(dataSeries2)
            assertThat(dataSeriesEntities).doesNotContain(dataSeries6)
        }

    @Test
    fun `should fetch the data series belonging to the default tenant`() =
        testDispatcherProvider.run {
            // given
            val tenant = tenantRepository.save(tenantPrototype.copy())
            val tenant2 = tenantRepository.save(tenantPrototype.copy(reference = "second-tenant"))
            val creator = userRepository.save(userPrototype.copy())
            val anotherCreator = userRepository.save(userPrototype.copy(username = "another-user"))
            val dataSeries1 = dataSeriesRepository.save(
                dataSeriesPrototype.copy(
                    tenantId = defaultTenant.id,
                    creatorId = anotherCreator.id,
                    sharingMode = SharingMode.WRITE
                )
            )
            val dataSeries2 = dataSeriesRepository.save(
                dataSeriesPrototype.copy(
                    tenantId = tenant.id,
                    creatorId = anotherCreator.id,
                    reference = "my-series-2",
                    sharingMode = SharingMode.WRITE,
                    displayName = "my-name-2",
                )
            )
            val dataSeries3 = dataSeriesRepository.save(
                dataSeriesPrototype.copy(
                    tenantId = tenant2.id,
                    creatorId = anotherCreator.id,
                    reference = "my-series-3",
                    sharingMode = SharingMode.NONE,
                    displayName = "my-name-3"
                )
            )
            val dataSeries4 = dataSeriesRepository.save(
                dataSeriesPrototype.copy(
                    tenantId = tenant2.id,
                    creatorId = creator.id,
                    reference = "my-series-4",
                    sharingMode = SharingMode.NONE,
                    displayName = "my-name-4"
                )
            )
            assertThat(dataSeriesRepository.findAll().count()).isEqualTo(4)

            //when
            val dataSeriesEntities = dataSeriesRepository.searchDataSeries(
                tenant = tenant2.reference,
                username = creator.username,
                pageable = Pageable.from(0, 3, Sort.of(Sort.Order("display_name")))
            ).content

            //then
            assertThat(dataSeriesEntities).all {
                hasSize(2)
                index(0).prop(DataSeriesEntity::id).isEqualTo(dataSeries1.id)
                index(1).prop(DataSeriesEntity::id).isEqualTo(dataSeries4.id)
            }
            assertThat(dataSeriesEntities).doesNotContain(dataSeries2)
            assertThat(dataSeriesEntities).doesNotContain(dataSeries3)
        }

    @Test
    fun `should return the correct count for the dataseries when fetched`() = testDispatcherProvider.run {
        // given
        val tenant = tenantRepository.save(tenantPrototype.copy())
        val creator = userRepository.save(userPrototype.copy())
        val dataSeries =
            dataSeriesRepository.save(dataSeriesPrototype.copy(tenantId = tenant.id, creatorId = creator.id))
        val noneDataSeries = dataSeriesRepository.save(
            dataSeriesPrototype.copy(
                tenantId = tenant.id,
                creatorId = creator.id,
                sharingMode = SharingMode.NONE,
                displayName = "ds-2",
                reference = "ref-2"
            )
        )
        assertThat(dataSeriesRepository.findAll().count()).isEqualTo(2)

        //when
        val pagedDataSeries = dataSeriesRepository.searchDataSeries(
            tenant = tenant.reference,
            username = creator.username,
            pageable = Pageable.from(0, 2, Sort.of(Sort.Order("display_name")))
        )

        //then
        assertThat(pagedDataSeries.totalSize).isEqualTo(2)
        assertThat(pagedDataSeries.content).all {
            hasSize(2)
            index(0).prop(DataSeriesEntity::id).isEqualTo(noneDataSeries.id)
            index(1).prop(DataSeriesEntity::id).isEqualTo(dataSeries.id)
        }
    }

    @Test
    fun `should fetch the references of requested dataSeries including the default`() = testDispatcherProvider.run {
        //given
        val tenant = tenantRepository.save(tenantPrototype)
        val creator = userRepository.save(userPrototype)
        val defaultCreator = userRepository.save(
            userPrototype.copy(
                username = "default-user",
                displayName = "Default test user for test"
            )
        )
        val randomCreator = userRepository.save(
            userPrototype.copy(
                username = "random-user",
                displayName = "random test user for test"
            )
        )

        val randomTenant =
            tenantRepository.save(tenantPrototype.copy(reference = "random_tenant"))
        dataSeriesRepository.save(
            dataSeriesPrototype.copy(
                tenantId = tenant.id,
                creatorId = creator.id,
                color = "red",
                sharingMode = SharingMode.WRITE
            )
        )
        dataSeriesRepository.save(
            dataSeriesPrototype.copy(
                tenantId = defaultTenant.id,
                creatorId = defaultCreator.id,
                color = "purple",
                displayName = "my-default-name",
                reference = "my-series-2",
                sharingMode = SharingMode.WRITE
            )
        )
        dataSeriesRepository.save(
            dataSeriesPrototype.copy(
                tenantId = tenant.id,
                creatorId = creator.id,
                color = "green",
                displayName = "my-green-name",
                reference = "my-series-3",
                sharingMode = SharingMode.NONE
            )
        )
        dataSeriesRepository.save(
            dataSeriesPrototype.copy(
                tenantId = randomTenant.id,
                creatorId = randomCreator.id,
                color = "blue",
                displayName = "my-blue-name",
                reference = "my-series-4",
                sharingMode = SharingMode.READONLY
            )
        )
        dataSeriesRepository.save(
            dataSeriesPrototype.copy(
                tenantId = tenant.id,
                creatorId = randomCreator.id,
                color = "brown",
                displayName = "my-brown-name",
                reference = "my-series-5",
                sharingMode = SharingMode.WRITE
            )
        )
        dataSeriesRepository.save(
            dataSeriesPrototype.copy(
                tenantId = tenant.id,
                creatorId = creator.id,
                color = "yellow",
                displayName = "my-yellow-name",
                reference = "my-series-6",
                sharingMode = SharingMode.WRITE
            )
        )
        dataSeriesRepository.save(
            dataSeriesPrototype.copy(
                tenantId = tenant.id,
                creatorId = randomCreator.id,
                color = "yellow",
                displayName = "my-series7-name",
                reference = "my-series-7",
                sharingMode = SharingMode.READONLY
            )
        )

        //when
        val found = dataSeriesRepository.findAllUpdatableReferencesByTenantAndReferences(
            tenant.reference,
            listOf(
                "my-series",
                "my-series-2",
                "my-series-3",
                "my-series-4",
                "my-series-6",
                "my-series-5",
                "my-series-7"
            ),
            creator.username
        )

        //then
        assertThat(found).all {
            hasSize(4)
            containsExactly("my-series", "my-series-3", "my-series-5", "my-series-6")
        }
    }

    @Test
    fun `should fetch data series for data names matching meter names without filters`() =
        testDispatcherProvider.run {
            // given
            val tenant = tenantRepository.save(tenantPrototype.copy())
            val creator = userRepository.save(userPrototype.copy())
            val meterSeries = dataSeriesRepository.save(
                dataSeriesPrototype.copy(
                    tenantId = tenant.id,
                    creatorId = creator.id,
                    dataType = DataType.METERS,
                    valueName = "meter-field-1"
                )
            )
            dataSeriesRepository.save(
                dataSeriesPrototype.copy(
                    tenantId = tenant.id,
                    creatorId = creator.id,
                    dataType = DataType.METERS,
                    valueName = "meter-field-2",
                    displayName = "my-name-2",
                    reference = "my-series-2"
                )
            )
            assertThat(dataSeriesRepository.findAll().count()).isEqualTo(2)

            //when
            val dataSeriesEntities = dataSeriesRepository.searchDataSeriesForDataNames(
                tenant = tenant.reference,
                username = creator.username,
                eventNames = listOf("event-field-1"),
                meterNames = listOf("meter-field-1"),
                pageable = Pageable.from(0, 10, Sort.of(Sort.Order("display_name")))
            ).content

            //then
            assertThat(dataSeriesEntities).all {
                hasSize(1)
                index(0).prop(DataSeriesEntity::id).isEqualTo(meterSeries.id)
                index(0).prop(DataSeriesEntity::valueName).isEqualTo("meter-field-1")
            }
        }

    @Test
    fun `should fetch data series for data names matching event names without filters`() =
        testDispatcherProvider.run {
            // given
            val tenant = tenantRepository.save(tenantPrototype.copy())
            val creator = userRepository.save(userPrototype.copy())
            val eventSeries = dataSeriesRepository.save(
                dataSeriesPrototype.copy(
                    tenantId = tenant.id,
                    creatorId = creator.id,
                    dataType = DataType.EVENTS,
                    valueName = "event-field-1"
                )
            )
            dataSeriesRepository.save(
                dataSeriesPrototype.copy(
                    tenantId = tenant.id,
                    creatorId = creator.id,
                    dataType = DataType.EVENTS,
                    valueName = "event-field-2",
                    displayName = "my-name-2",
                    reference = "my-series-2"
                )
            )
            assertThat(dataSeriesRepository.findAll().count()).isEqualTo(2)

            //when
            val dataSeriesEntities = dataSeriesRepository.searchDataSeriesForDataNames(
                tenant = tenant.reference,
                username = creator.username,
                eventNames = listOf("event-field-1"),
                meterNames = listOf("meter-field-1"),
                pageable = Pageable.from(0, 10, Sort.of(Sort.Order("display_name")))
            ).content

            //then
            assertThat(dataSeriesEntities).all {
                hasSize(1)
                index(0).prop(DataSeriesEntity::id).isEqualTo(eventSeries.id)
                index(0).prop(DataSeriesEntity::valueName).isEqualTo("event-field-1")
            }
        }

    @Test
    fun `should fetch data series for data names matching both event and meter names without filters`() =
        testDispatcherProvider.run {
            // given
            val tenant = tenantRepository.save(tenantPrototype.copy())
            val creator = userRepository.save(userPrototype.copy())
            val meterSeries = dataSeriesRepository.save(
                dataSeriesPrototype.copy(
                    tenantId = tenant.id,
                    creatorId = creator.id,
                    dataType = DataType.METERS,
                    valueName = "meter-field-1"
                )
            )
            val eventSeries = dataSeriesRepository.save(
                dataSeriesPrototype.copy(
                    tenantId = tenant.id,
                    creatorId = creator.id,
                    dataType = DataType.EVENTS,
                    valueName = "event-field-1",
                    displayName = "my-name-2",
                    reference = "my-series-2"
                )
            )
            dataSeriesRepository.save(
                dataSeriesPrototype.copy(
                    tenantId = tenant.id,
                    creatorId = creator.id,
                    dataType = DataType.METERS,
                    valueName = "meter-field-other",
                    displayName = "my-name-3",
                    reference = "my-series-3"
                )
            )
            assertThat(dataSeriesRepository.findAll().count()).isEqualTo(3)

            //when
            val dataSeriesEntities = dataSeriesRepository.searchDataSeriesForDataNames(
                tenant = tenant.reference,
                username = creator.username,
                eventNames = listOf("event-field-1"),
                meterNames = listOf("meter-field-1"),
                pageable = Pageable.from(0, 10, Sort.of(Sort.Order("display_name")))
            ).content

            //then
            assertThat(dataSeriesEntities).all {
                hasSize(2)
                index(0).prop(DataSeriesEntity::id).isEqualTo(meterSeries.id)
                index(1).prop(DataSeriesEntity::id).isEqualTo(eventSeries.id)
            }
        }

    @Test
    fun `should return empty result without error when both event and meter name collections are empty without filters`() =
        testDispatcherProvider.run {
            // given
            val tenant = tenantRepository.save(tenantPrototype.copy())
            val creator = userRepository.save(userPrototype.copy())
            dataSeriesRepository.save(
                dataSeriesPrototype.copy(
                    tenantId = tenant.id,
                    creatorId = creator.id,
                    dataType = DataType.METERS,
                    valueName = "meter-field-1"
                )
            )
            dataSeriesRepository.save(
                dataSeriesPrototype.copy(
                    tenantId = tenant.id,
                    creatorId = creator.id,
                    dataType = DataType.EVENTS,
                    valueName = "event-field-1",
                    displayName = "my-name-2",
                    reference = "my-series-2"
                )
            )
            assertThat(dataSeriesRepository.findAll().count()).isEqualTo(2)

            //when
            val dataSeriesEntities = dataSeriesRepository.searchDataSeriesForDataNames(
                tenant = tenant.reference,
                username = creator.username,
                eventNames = emptyList(),
                meterNames = emptyList(),
                pageable = Pageable.from(0, 10, Sort.of(Sort.Order("display_name")))
            ).content

            //then
            assertThat(dataSeriesEntities).isEmpty()
        }

    @Test
    fun `should return empty result without error when both event and meter name collections are empty with filters`() =
        testDispatcherProvider.run {
            // given
            val tenant = tenantRepository.save(tenantPrototype.copy())
            val creator = userRepository.save(userPrototype.copy())
            dataSeriesRepository.save(
                dataSeriesPrototype.copy(
                    tenantId = tenant.id,
                    creatorId = creator.id,
                    dataType = DataType.METERS,
                    valueName = "meter-field-1",
                    displayName = "matching-meter"
                )
            )
            dataSeriesRepository.save(
                dataSeriesPrototype.copy(
                    tenantId = tenant.id,
                    creatorId = creator.id,
                    dataType = DataType.EVENTS,
                    valueName = "event-field-1",
                    displayName = "matching-event",
                    reference = "my-series-2"
                )
            )
            assertThat(dataSeriesRepository.findAll().count()).isEqualTo(2)

            //when
            val dataSeriesEntities = dataSeriesRepository.searchDataSeriesForDataNames(
                tenant = tenant.reference,
                username = creator.username,
                eventNames = emptyList(),
                meterNames = emptyList(),
                filters = listOf("%matching%"),
                pageable = Pageable.from(0, 10, Sort.of(Sort.Order("display_name")))
            ).content

            //then
            assertThat(dataSeriesEntities).isEmpty()
        }

    @Test
    fun `should return empty result for data names when no names match without filters`() =
        testDispatcherProvider.run {
            // given
            val tenant = tenantRepository.save(tenantPrototype.copy())
            val creator = userRepository.save(userPrototype.copy())
            dataSeriesRepository.save(
                dataSeriesPrototype.copy(
                    tenantId = tenant.id,
                    creatorId = creator.id,
                    dataType = DataType.METERS,
                    valueName = "meter-field-1"
                )
            )
            dataSeriesRepository.save(
                dataSeriesPrototype.copy(
                    tenantId = tenant.id,
                    creatorId = creator.id,
                    dataType = DataType.EVENTS,
                    valueName = "event-field-1",
                    displayName = "my-name-2",
                    reference = "my-series-2"
                )
            )
            assertThat(dataSeriesRepository.findAll().count()).isEqualTo(2)

            //when
            val dataSeriesEntities = dataSeriesRepository.searchDataSeriesForDataNames(
                tenant = tenant.reference,
                username = creator.username,
                eventNames = listOf("no-match-event"),
                meterNames = listOf("no-match-meter"),
                pageable = Pageable.from(0, 10, Sort.of(Sort.Order("display_name")))
            ).content

            //then
            assertThat(dataSeriesEntities).isEmpty()
        }

    @Test
    fun `should not return data series with sharing mode none for other users for data names without filters`() =
        testDispatcherProvider.run {
            // given
            val tenant = tenantRepository.save(tenantPrototype.copy())
            val creator = userRepository.save(userPrototype.copy())
            val anotherCreator = userRepository.save(userPrototype.copy(username = "another-user"))
            val ownSeries = dataSeriesRepository.save(
                dataSeriesPrototype.copy(
                    tenantId = tenant.id,
                    creatorId = creator.id,
                    dataType = DataType.METERS,
                    valueName = "meter-field-1",
                    sharingMode = SharingMode.NONE
                )
            )
            val sharedSeries = dataSeriesRepository.save(
                dataSeriesPrototype.copy(
                    tenantId = tenant.id,
                    creatorId = anotherCreator.id,
                    dataType = DataType.METERS,
                    valueName = "meter-field-1",
                    displayName = "my-name-2",
                    reference = "my-series-2",
                    sharingMode = SharingMode.WRITE
                )
            )
            val noneSeries = dataSeriesRepository.save(
                dataSeriesPrototype.copy(
                    tenantId = tenant.id,
                    creatorId = anotherCreator.id,
                    dataType = DataType.METERS,
                    valueName = "meter-field-1",
                    displayName = "my-name-3",
                    reference = "my-series-3",
                    sharingMode = SharingMode.NONE
                )
            )
            assertThat(dataSeriesRepository.findAll().count()).isEqualTo(3)

            //when
            val dataSeriesEntities = dataSeriesRepository.searchDataSeriesForDataNames(
                tenant = tenant.reference,
                username = creator.username,
                eventNames = listOf("event-field-1"),
                meterNames = listOf("meter-field-1"),
                pageable = Pageable.from(0, 10, Sort.of(Sort.Order("display_name")))
            ).content

            //then
            assertThat(dataSeriesEntities).all {
                hasSize(2)
                index(0).prop(DataSeriesEntity::id).isEqualTo(ownSeries.id)
                index(1).prop(DataSeriesEntity::id).isEqualTo(sharedSeries.id)
            }
            assertThat(dataSeriesEntities).doesNotContain(noneSeries)
        }

    @Test
    fun `should fetch data series for data names only from the specified tenant without filters`() =
        testDispatcherProvider.run {
            // given
            val tenant = tenantRepository.save(tenantPrototype.copy())
            val otherTenant = tenantRepository.save(tenantPrototype.copy(reference = "other-tenant"))
            val creator = userRepository.save(userPrototype.copy())
            dataSeriesRepository.save(
                dataSeriesPrototype.copy(
                    tenantId = tenant.id,
                    creatorId = creator.id,
                    dataType = DataType.METERS,
                    valueName = "meter-field-1"
                )
            )
            val otherTenantSeries = dataSeriesRepository.save(
                dataSeriesPrototype.copy(
                    tenantId = otherTenant.id,
                    creatorId = creator.id,
                    dataType = DataType.METERS,
                    valueName = "meter-field-1",
                    displayName = "my-name-2",
                    reference = "my-series-2"
                )
            )
            assertThat(dataSeriesRepository.findAll().count()).isEqualTo(2)

            //when
            val dataSeriesEntities = dataSeriesRepository.searchDataSeriesForDataNames(
                tenant = otherTenant.reference,
                username = creator.username,
                eventNames = listOf("event-field-1"),
                meterNames = listOf("meter-field-1"),
                pageable = Pageable.from(0, 10, Sort.of(Sort.Order("display_name")))
            ).content

            //then
            assertThat(dataSeriesEntities).all {
                hasSize(1)
                index(0).prop(DataSeriesEntity::id).isEqualTo(otherTenantSeries.id)
            }
        }

    @Test
    fun `should include default tenant data series for data names without filters`() =
        testDispatcherProvider.run {
            // given
            val tenant = tenantRepository.save(tenantPrototype.copy())
            val creator = userRepository.save(userPrototype.copy())
            val defaultCreator = userRepository.save(
                userPrototype.copy(
                    username = "default-user",
                    displayName = "Default test user for test"
                )
            )
            val tenantSeries = dataSeriesRepository.save(
                dataSeriesPrototype.copy(
                    tenantId = tenant.id,
                    creatorId = creator.id,
                    dataType = DataType.METERS,
                    valueName = "meter-field-1"
                )
            )
            val defaultSeries = dataSeriesRepository.save(
                dataSeriesPrototype.copy(
                    tenantId = defaultTenant.id,
                    creatorId = defaultCreator.id,
                    dataType = DataType.METERS,
                    valueName = "meter-field-1",
                    displayName = "default-meter",
                    reference = "my-series-2",
                    sharingMode = SharingMode.WRITE
                )
            )
            assertThat(dataSeriesRepository.findAll().count()).isEqualTo(2)

            //when
            val dataSeriesEntities = dataSeriesRepository.searchDataSeriesForDataNames(
                tenant = tenant.reference,
                username = creator.username,
                eventNames = listOf("event-field-1"),
                meterNames = listOf("meter-field-1"),
                pageable = Pageable.from(0, 10, Sort.of(Sort.Order("display_name")))
            ).content

            //then
            assertThat(dataSeriesEntities).all {
                hasSize(2)
                index(0).prop(DataSeriesEntity::id).isEqualTo(defaultSeries.id)
                index(0).prop(DataSeriesEntity::tenantId).isEqualTo(defaultTenant.id)
                index(0).prop(DataSeriesEntity::creatorId).isEqualTo(-1)
                index(0).prop(DataSeriesEntity::sharingMode).isEqualTo(SharingMode.READONLY)
                index(1).prop(DataSeriesEntity::id).isEqualTo(tenantSeries.id)
                index(1).prop(DataSeriesEntity::creatorId).isEqualTo(creator.id)
            }
        }

    @Test
    fun `should not match event names against meter data series for data names without filters`() =
        testDispatcherProvider.run {
            // given
            val tenant = tenantRepository.save(tenantPrototype.copy())
            val creator = userRepository.save(userPrototype.copy())
            dataSeriesRepository.save(
                dataSeriesPrototype.copy(
                    tenantId = tenant.id,
                    creatorId = creator.id,
                    dataType = DataType.METERS,
                    valueName = "shared-field"
                )
            )
            val eventSeries = dataSeriesRepository.save(
                dataSeriesPrototype.copy(
                    tenantId = tenant.id,
                    creatorId = creator.id,
                    dataType = DataType.EVENTS,
                    valueName = "shared-field",
                    displayName = "my-name-2",
                    reference = "my-series-2"
                )
            )
            assertThat(dataSeriesRepository.findAll().count()).isEqualTo(2)

            //when
            val dataSeriesEntities = dataSeriesRepository.searchDataSeriesForDataNames(
                tenant = tenant.reference,
                username = creator.username,
                eventNames = listOf("shared-field"),
                meterNames = listOf("no-match"),
                pageable = Pageable.from(0, 10, Sort.of(Sort.Order("display_name")))
            ).content

            //then
            assertThat(dataSeriesEntities).all {
                hasSize(1)
                index(0).prop(DataSeriesEntity::id).isEqualTo(eventSeries.id)
            }
        }

    @Test
    fun `should return the correct count for data names without filters`() =
        testDispatcherProvider.run {
            // given
            val tenant = tenantRepository.save(tenantPrototype.copy())
            val creator = userRepository.save(userPrototype.copy())
            dataSeriesRepository.save(
                dataSeriesPrototype.copy(
                    tenantId = tenant.id,
                    creatorId = creator.id,
                    dataType = DataType.METERS,
                    valueName = "meter-field-1"
                )
            )
            dataSeriesRepository.save(
                dataSeriesPrototype.copy(
                    tenantId = tenant.id,
                    creatorId = creator.id,
                    dataType = DataType.EVENTS,
                    valueName = "event-field-1",
                    displayName = "my-name-2",
                    reference = "my-series-2"
                )
            )
            dataSeriesRepository.save(
                dataSeriesPrototype.copy(
                    tenantId = tenant.id,
                    creatorId = creator.id,
                    dataType = DataType.METERS,
                    valueName = "meter-field-other",
                    displayName = "my-name-3",
                    reference = "my-series-3"
                )
            )
            assertThat(dataSeriesRepository.findAll().count()).isEqualTo(3)

            //when
            val pagedDataSeries = dataSeriesRepository.searchDataSeriesForDataNames(
                tenant = tenant.reference,
                username = creator.username,
                eventNames = listOf("event-field-1"),
                meterNames = listOf("meter-field-1"),
                pageable = Pageable.from(0, 10, Sort.of(Sort.Order("display_name")))
            )

            //then
            assertThat(pagedDataSeries.totalSize).isEqualTo(2)
            assertThat(pagedDataSeries.content).hasSize(2)
        }

    @Test
    fun `should fetch data series for data names matching meter names with filters`() =
        testDispatcherProvider.run {
            // given
            val tenant = tenantRepository.save(tenantPrototype.copy())
            val creator = userRepository.save(userPrototype.copy())
            val matchingSeries = dataSeriesRepository.save(
                dataSeriesPrototype.copy(
                    tenantId = tenant.id,
                    creatorId = creator.id,
                    dataType = DataType.METERS,
                    valueName = "meter-field-1",
                    displayName = "matching-display"
                )
            )
            dataSeriesRepository.save(
                dataSeriesPrototype.copy(
                    tenantId = tenant.id,
                    creatorId = creator.id,
                    dataType = DataType.METERS,
                    valueName = "meter-field-1",
                    displayName = "other-display",
                    reference = "my-series-2"
                )
            )
            assertThat(dataSeriesRepository.findAll().count()).isEqualTo(2)

            //when
            val dataSeriesEntities = dataSeriesRepository.searchDataSeriesForDataNames(
                tenant = tenant.reference,
                username = creator.username,
                eventNames = listOf("event-field-1"),
                meterNames = listOf("meter-field-1"),
                filters = listOf("%matching%"),
                pageable = Pageable.from(0, 10, Sort.of(Sort.Order("display_name")))
            ).content

            //then
            assertThat(dataSeriesEntities).all {
                hasSize(1)
                index(0).prop(DataSeriesEntity::id).isEqualTo(matchingSeries.id)
                index(0).prop(DataSeriesEntity::displayName).isEqualTo("matching-display")
            }
        }

    @Test
    fun `should fetch data series for data names with filter on fieldName`() =
        testDispatcherProvider.run {
            // given
            val tenant = tenantRepository.save(tenantPrototype.copy())
            val creator = userRepository.save(userPrototype.copy())
            val anotherCreator = userRepository.save(userPrototype.copy(username = "another-user"))
            val matchingSeries = dataSeriesRepository.save(
                dataSeriesPrototype.copy(
                    tenantId = tenant.id,
                    creatorId = anotherCreator.id,
                    dataType = DataType.METERS,
                    fieldName = "the-field-1",
                    valueName = "meter-field-1",
                    displayName = "my-name-2",
                    reference = "my-series-2"
                )
            )
            dataSeriesRepository.save(
                dataSeriesPrototype.copy(
                    tenantId = tenant.id,
                    creatorId = anotherCreator.id,
                    dataType = DataType.EVENTS,
                    fieldName = "the-field-2",
                    valueName = "event-field-1",
                    displayName = "my-name-3",
                    reference = "my-series-3"
                )
            )
            assertThat(dataSeriesRepository.findAll().count()).isEqualTo(2)

            //when
            val dataSeriesEntities = dataSeriesRepository.searchDataSeriesForDataNames(
                tenant = tenant.reference,
                username = creator.username,
                eventNames = listOf("event-field-1"),
                meterNames = listOf("meter-field-1"),
                filters = listOf("th%fie%1%"),
                pageable = Pageable.from(0, 10, Sort.of(Sort.Order("display_name")))
            ).content

            //then
            assertThat(dataSeriesEntities).all {
                hasSize(1)
                index(0).prop(DataSeriesEntity::id).isEqualTo(matchingSeries.id)
                index(0).prop(DataSeriesEntity::valueName).isEqualTo("meter-field-1")
            }
        }

    @Test
    fun `should fetch data series for data names with filter on valueName`() =
        testDispatcherProvider.run {
            // given
            val tenant = tenantRepository.save(tenantPrototype.copy())
            val creator = userRepository.save(userPrototype.copy())
            val anotherCreator = userRepository.save(userPrototype.copy(username = "another-user"))
            val matchingSeries = dataSeriesRepository.save(
                dataSeriesPrototype.copy(
                    tenantId = tenant.id,
                    creatorId = anotherCreator.id,
                    dataType = DataType.METERS,
                    valueName = "meter-field-1",
                    displayName = "my-name-2",
                    reference = "my-series-2"
                )
            )
            dataSeriesRepository.save(
                dataSeriesPrototype.copy(
                    tenantId = tenant.id,
                    creatorId = anotherCreator.id,
                    dataType = DataType.EVENTS,
                    valueName = "event-field-1",
                    displayName = "my-name-3",
                    reference = "my-series-3"
                )
            )
            assertThat(dataSeriesRepository.findAll().count()).isEqualTo(2)

            //when
            val dataSeriesEntities = dataSeriesRepository.searchDataSeriesForDataNames(
                tenant = tenant.reference,
                username = creator.username,
                eventNames = listOf("event-field-1"),
                meterNames = listOf("meter-field-1"),
                filters = listOf("%meter-f%"),
                pageable = Pageable.from(0, 10, Sort.of(Sort.Order("display_name")))
            ).content

            //then
            assertThat(dataSeriesEntities).all {
                hasSize(1)
                index(0).prop(DataSeriesEntity::id).isEqualTo(matchingSeries.id)
                index(0).prop(DataSeriesEntity::valueName).isEqualTo("meter-field-1")
            }
        }

    @Test
    fun `should fetch data series for data names with filter on data type`() =
        testDispatcherProvider.run {
            // given
            val tenant = tenantRepository.save(tenantPrototype.copy())
            val creator = userRepository.save(userPrototype.copy())
            val anotherCreator = userRepository.save(userPrototype.copy(username = "another-user"))
            dataSeriesRepository.save(
                dataSeriesPrototype.copy(
                    tenantId = tenant.id,
                    creatorId = anotherCreator.id,
                    dataType = DataType.METERS,
                    valueName = "meter-field-1",
                    displayName = "my-name-2",
                    reference = "my-series-2"
                )
            )
            val eventSeries = dataSeriesRepository.save(
                dataSeriesPrototype.copy(
                    tenantId = tenant.id,
                    creatorId = anotherCreator.id,
                    dataType = DataType.EVENTS,
                    valueName = "event-field-1",
                    displayName = "my-name-3",
                    reference = "my-series-3"
                )
            )
            assertThat(dataSeriesRepository.findAll().count()).isEqualTo(2)

            //when
            val dataSeriesEntities = dataSeriesRepository.searchDataSeriesForDataNames(
                tenant = tenant.reference,
                username = creator.username,
                eventNames = listOf("event-field-1"),
                meterNames = listOf("meter-field-1"),
                filters = listOf("%even%"),
                pageable = Pageable.from(0, 10, Sort.of(Sort.Order("display_name")))
            ).content

            //then
            assertThat(dataSeriesEntities).all {
                hasSize(1)
                index(0).prop(DataSeriesEntity::id).isEqualTo(eventSeries.id)
                index(0).prop(DataSeriesEntity::dataType).isEqualTo(DataType.EVENTS)
            }
        }

    @Test
    fun `should fetch data series for data names with filter on display name`() =
        testDispatcherProvider.run {
            // given
            val tenant = tenantRepository.save(tenantPrototype.copy())
            val creator = userRepository.save(userPrototype.copy())
            val matchingSeries = dataSeriesRepository.save(
                dataSeriesPrototype.copy(
                    tenantId = tenant.id,
                    creatorId = creator.id,
                    dataType = DataType.METERS,
                    valueName = "meter-field-1",
                    displayName = "special-display"
                )
            )
            dataSeriesRepository.save(
                dataSeriesPrototype.copy(
                    tenantId = tenant.id,
                    creatorId = creator.id,
                    dataType = DataType.METERS,
                    valueName = "meter-field-1",
                    displayName = "other-name",
                    reference = "my-series-2"
                )
            )
            assertThat(dataSeriesRepository.findAll().count()).isEqualTo(2)

            //when
            val dataSeriesEntities = dataSeriesRepository.searchDataSeriesForDataNames(
                tenant = tenant.reference,
                username = creator.username,
                eventNames = listOf("event-field-1"),
                meterNames = listOf("meter-field-1"),
                filters = listOf("%sPEcIa%"),
                pageable = Pageable.from(0, 10, Sort.of(Sort.Order("display_name")))
            ).content

            //then
            assertThat(dataSeriesEntities).all {
                hasSize(1)
                index(0).prop(DataSeriesEntity::id).isEqualTo(matchingSeries.id)
                index(0).prop(DataSeriesEntity::displayName).isEqualTo("special-display")
            }
        }

    @Test
    fun `should fetch data series for data names with filter on user name`() =
        testDispatcherProvider.run {
            // given
            val tenant = tenantRepository.save(tenantPrototype.copy())
            val creator = userRepository.save(userPrototype.copy())
            val anotherCreator = userRepository.save(userPrototype.copy(username = "another-user"))
            dataSeriesRepository.save(
                dataSeriesPrototype.copy(
                    tenantId = tenant.id,
                    creatorId = creator.id,
                    dataType = DataType.METERS,
                    valueName = "meter-field-1",
                    sharingMode = SharingMode.NONE
                )
            )
            val matchingSeries = dataSeriesRepository.save(
                dataSeriesPrototype.copy(
                    tenantId = tenant.id,
                    creatorId = anotherCreator.id,
                    dataType = DataType.METERS,
                    valueName = "meter-field-1",
                    displayName = "my-name-2",
                    reference = "my-series-2"
                )
            )
            assertThat(dataSeriesRepository.findAll().count()).isEqualTo(2)

            //when
            val dataSeriesEntities = dataSeriesRepository.searchDataSeriesForDataNames(
                tenant = tenant.reference,
                username = creator.username,
                eventNames = listOf("event-field-1"),
                meterNames = listOf("meter-field-1"),
                filters = listOf("%another%"),
                pageable = Pageable.from(0, 10, Sort.of(Sort.Order("display_name")))
            ).content

            //then
            assertThat(dataSeriesEntities).all {
                hasSize(1)
                index(0).prop(DataSeriesEntity::id).isEqualTo(matchingSeries.id)
            }
        }

    @Test
    fun `should fetch data series for data names with filter on creator display name`() =
        testDispatcherProvider.run {
            // given
            val tenant = tenantRepository.save(tenantPrototype.copy())
            val creator = userRepository.save(userPrototype.copy())
            val anotherCreator =
                userRepository.save(userPrototype.copy(username = "another-user", displayName = "unique-user"))
            dataSeriesRepository.save(
                dataSeriesPrototype.copy(
                    tenantId = tenant.id,
                    creatorId = creator.id,
                    dataType = DataType.METERS,
                    valueName = "meter-field-1"
                )
            )
            val matchingSeries = dataSeriesRepository.save(
                dataSeriesPrototype.copy(
                    tenantId = tenant.id,
                    creatorId = anotherCreator.id,
                    dataType = DataType.METERS,
                    valueName = "meter-field-1",
                    displayName = "my-name-2",
                    reference = "my-series-2"
                )
            )
            assertThat(dataSeriesRepository.findAll().count()).isEqualTo(2)

            //when
            val dataSeriesEntities = dataSeriesRepository.searchDataSeriesForDataNames(
                tenant = tenant.reference,
                username = creator.username,
                eventNames = listOf("event-field-1"),
                meterNames = listOf("meter-field-1"),
                filters = listOf("%unique%"),
                pageable = Pageable.from(0, 10, Sort.of(Sort.Order("display_name")))
            ).content

            //then
            assertThat(dataSeriesEntities).all {
                hasSize(1)
                index(0).prop(DataSeriesEntity::id).isEqualTo(matchingSeries.id)
            }
        }

    @Test
    fun `should fetch nothing for data names if filters don't match`() =
        testDispatcherProvider.run {
            // given
            val tenant = tenantRepository.save(tenantPrototype.copy())
            val creator = userRepository.save(userPrototype.copy())
            dataSeriesRepository.save(
                dataSeriesPrototype.copy(
                    tenantId = tenant.id,
                    creatorId = creator.id,
                    dataType = DataType.METERS,
                    valueName = "meter-field-1"
                )
            )
            dataSeriesRepository.save(
                dataSeriesPrototype.copy(
                    tenantId = tenant.id,
                    creatorId = creator.id,
                    dataType = DataType.EVENTS,
                    valueName = "event-field-1",
                    displayName = "my-name-2",
                    reference = "my-series-2"
                )
            )
            assertThat(dataSeriesRepository.findAll().count()).isEqualTo(2)

            //when
            val dataSeriesEntities = dataSeriesRepository.searchDataSeriesForDataNames(
                tenant = tenant.reference,
                username = creator.username,
                eventNames = listOf("event-field-1"),
                meterNames = listOf("meter-field-1"),
                filters = listOf("%no-match-at-all%"),
                pageable = Pageable.from(0, 10, Sort.of(Sort.Order("display_name")))
            ).content

            //then
            assertThat(dataSeriesEntities).isEmpty()
        }

    @Test
    fun `should fetch nothing for data names if data names don't match even when filters match`() =
        testDispatcherProvider.run {
            // given
            val tenant = tenantRepository.save(tenantPrototype.copy())
            val creator = userRepository.save(userPrototype.copy())
            dataSeriesRepository.save(
                dataSeriesPrototype.copy(
                    tenantId = tenant.id,
                    creatorId = creator.id,
                    dataType = DataType.METERS,
                    valueName = "meter-field-1",
                    displayName = "matching-display"
                )
            )
            assertThat(dataSeriesRepository.findAll().count()).isEqualTo(1)

            //when
            val dataSeriesEntities = dataSeriesRepository.searchDataSeriesForDataNames(
                tenant = tenant.reference,
                username = creator.username,
                eventNames = listOf("no-match-event"),
                meterNames = listOf("no-match-meter"),
                filters = listOf("%matching%"),
                pageable = Pageable.from(0, 10, Sort.of(Sort.Order("display_name")))
            ).content

            //then
            assertThat(dataSeriesEntities).isEmpty()
        }

    @Test
    fun `should not return data series with sharing mode none for other users for data names with filters`() =
        testDispatcherProvider.run {
            // given
            val tenant = tenantRepository.save(tenantPrototype.copy())
            val creator = userRepository.save(userPrototype.copy())
            val anotherCreator = userRepository.save(userPrototype.copy(username = "another-user"))
            val ownSeries = dataSeriesRepository.save(
                dataSeriesPrototype.copy(
                    tenantId = tenant.id,
                    creatorId = creator.id,
                    dataType = DataType.METERS,
                    valueName = "meter-field-1",
                    sharingMode = SharingMode.NONE,
                    displayName = "matching-own"
                )
            )
            val sharedSeries = dataSeriesRepository.save(
                dataSeriesPrototype.copy(
                    tenantId = tenant.id,
                    creatorId = anotherCreator.id,
                    dataType = DataType.METERS,
                    valueName = "meter-field-1",
                    displayName = "matching-shared",
                    reference = "my-series-2",
                    sharingMode = SharingMode.WRITE
                )
            )
            val noneSeries = dataSeriesRepository.save(
                dataSeriesPrototype.copy(
                    tenantId = tenant.id,
                    creatorId = anotherCreator.id,
                    dataType = DataType.METERS,
                    valueName = "meter-field-1",
                    displayName = "matching-none",
                    reference = "my-series-3",
                    sharingMode = SharingMode.NONE
                )
            )
            assertThat(dataSeriesRepository.findAll().count()).isEqualTo(3)

            //when
            val dataSeriesEntities = dataSeriesRepository.searchDataSeriesForDataNames(
                tenant = tenant.reference,
                username = creator.username,
                eventNames = listOf("event-field-1"),
                meterNames = listOf("meter-field-1"),
                filters = listOf("%matching%"),
                pageable = Pageable.from(0, 10, Sort.of(Sort.Order("display_name")))
            ).content

            //then
            assertThat(dataSeriesEntities).all {
                hasSize(2)
                index(0).prop(DataSeriesEntity::id).isEqualTo(ownSeries.id)
                index(1).prop(DataSeriesEntity::id).isEqualTo(sharedSeries.id)
            }
            assertThat(dataSeriesEntities).doesNotContain(noneSeries)
        }

    @Test
    fun `should include default tenant data series for data names with filters`() =
        testDispatcherProvider.run {
            // given
            val tenant = tenantRepository.save(tenantPrototype.copy())
            val creator = userRepository.save(userPrototype.copy())
            val defaultCreator = userRepository.save(
                userPrototype.copy(
                    username = "default-user",
                    displayName = "Default test user for test"
                )
            )
            val tenantSeries = dataSeriesRepository.save(
                dataSeriesPrototype.copy(
                    tenantId = tenant.id,
                    creatorId = creator.id,
                    dataType = DataType.METERS,
                    valueName = "meter-field-1",
                    displayName = "matching-tenant"
                )
            )
            val defaultSeries = dataSeriesRepository.save(
                dataSeriesPrototype.copy(
                    tenantId = defaultTenant.id,
                    creatorId = defaultCreator.id,
                    dataType = DataType.METERS,
                    valueName = "meter-field-1",
                    displayName = "matching-default",
                    reference = "my-series-2",
                    sharingMode = SharingMode.WRITE
                )
            )
            assertThat(dataSeriesRepository.findAll().count()).isEqualTo(2)

            //when
            val dataSeriesEntities = dataSeriesRepository.searchDataSeriesForDataNames(
                tenant = tenant.reference,
                username = creator.username,
                eventNames = listOf("event-field-1"),
                meterNames = listOf("meter-field-1"),
                filters = listOf("%matching%"),
                pageable = Pageable.from(0, 10, Sort.of(Sort.Order("display_name")))
            ).content

            //then
            assertThat(dataSeriesEntities).all {
                hasSize(2)
                index(0).prop(DataSeriesEntity::id).isEqualTo(defaultSeries.id)
                index(0).prop(DataSeriesEntity::tenantId).isEqualTo(defaultTenant.id)
                index(0).prop(DataSeriesEntity::creatorId).isEqualTo(-1)
                index(0).prop(DataSeriesEntity::sharingMode).isEqualTo(SharingMode.READONLY)
                index(1).prop(DataSeriesEntity::id).isEqualTo(tenantSeries.id)
                index(1).prop(DataSeriesEntity::creatorId).isEqualTo(creator.id)
            }
        }

    @Test
    fun `should not include default tenant data series for data names with filters when filter does not match`() =
        testDispatcherProvider.run {
            // given
            val tenant = tenantRepository.save(tenantPrototype.copy())
            val creator = userRepository.save(userPrototype.copy())
            val defaultCreator = userRepository.save(
                userPrototype.copy(
                    username = "default-user",
                    displayName = "Default test user for test"
                )
            )
            val tenantSeries = dataSeriesRepository.save(
                dataSeriesPrototype.copy(
                    tenantId = tenant.id,
                    creatorId = creator.id,
                    dataType = DataType.METERS,
                    valueName = "meter-field-1",
                    displayName = "matching-tenant"
                )
            )
            val defaultSeries = dataSeriesRepository.save(
                dataSeriesPrototype.copy(
                    tenantId = defaultTenant.id,
                    creatorId = defaultCreator.id,
                    dataType = DataType.METERS,
                    valueName = "meter-field-1",
                    displayName = "purple-series",
                    reference = "my-series-2",
                    sharingMode = SharingMode.WRITE
                )
            )
            assertThat(dataSeriesRepository.findAll().count()).isEqualTo(2)

            //when
            val dataSeriesEntities = dataSeriesRepository.searchDataSeriesForDataNames(
                tenant = tenant.reference,
                username = creator.username,
                eventNames = listOf("event-field-1"),
                meterNames = listOf("meter-field-1"),
                filters = listOf("%matching%"),
                pageable = Pageable.from(0, 10, Sort.of(Sort.Order("display_name")))
            ).content

            //then
            assertThat(dataSeriesEntities).all {
                hasSize(1)
                index(0).prop(DataSeriesEntity::id).isEqualTo(tenantSeries.id)
            }
            assertThat(dataSeriesEntities).doesNotContain(defaultSeries)
        }

    @Test
    fun `should retrieve data series for data names with multiple filters matching different criteria`() =
        testDispatcherProvider.run {
            // given
            val tenant = tenantRepository.save(tenantPrototype.copy())
            val creator = userRepository.save(userPrototype.copy())
            val anotherCreator =
                userRepository.save(userPrototype.copy(username = "another-user", displayName = "unique"))

            dataSeriesRepository.save(
                dataSeriesPrototype.copy(
                    tenantId = tenant.id,
                    creatorId = creator.id,
                    dataType = DataType.METERS,
                    valueName = "meter-no-match",
                )
            )
            val dataSeriesWithIdealUser = dataSeriesRepository.save(
                dataSeriesPrototype.copy(
                    tenantId = tenant.id,
                    creatorId = anotherCreator.id,
                    reference = "my-series-2",
                    dataType = DataType.EVENTS,
                    valueName = "event-field-1",
                    sharingMode = SharingMode.WRITE,
                    displayName = "my-display-name"
                )
            )
            val dataSeriesWithIdealField = dataSeriesRepository.save(
                dataSeriesPrototype.copy(
                    tenantId = tenant.id,
                    creatorId = creator.id,
                    displayName = "ds-with-user",
                    reference = "my-series-3",
                    dataType = DataType.METERS,
                    valueName = "foo"
                )
            )
            assertThat(dataSeriesRepository.findAll().count()).isEqualTo(3)

            //when
            val dataSeriesEntities = dataSeriesRepository.searchDataSeriesForDataNames(
                tenant = tenant.reference,
                username = creator.username,
                eventNames = listOf("event-field-1"),
                meterNames = listOf("foo"),
                filters = listOf("%foo%", "%uNIQ%"),
                pageable = Pageable.from(0, 10, Sort.of(Sort.Order("display_name")))
            ).content

            //then
            assertThat(dataSeriesEntities).all {
                hasSize(2)
                index(0).prop(DataSeriesEntity::id).isEqualTo(dataSeriesWithIdealField.id)
                index(0).prop(DataSeriesEntity::reference).isEqualTo(dataSeriesWithIdealField.reference)
                index(0).prop(DataSeriesEntity::creatorId).isEqualTo(dataSeriesWithIdealField.creatorId)
                index(0).prop(DataSeriesEntity::displayName).isEqualTo(dataSeriesWithIdealField.displayName)
                index(1).prop(DataSeriesEntity::id).isEqualTo(dataSeriesWithIdealUser.id)
                index(1).prop(DataSeriesEntity::reference).isEqualTo(dataSeriesWithIdealUser.reference)
                index(1).prop(DataSeriesEntity::creatorId).isEqualTo(dataSeriesWithIdealUser.creatorId)
                index(1).prop(DataSeriesEntity::displayName).isEqualTo(dataSeriesWithIdealUser.displayName)
            }
        }

    @Test
    fun `should return the correct count for data names with filters`() =
        testDispatcherProvider.run {
            // given
            val tenant = tenantRepository.save(tenantPrototype.copy())
            val creator = userRepository.save(userPrototype.copy())
            dataSeriesRepository.save(
                dataSeriesPrototype.copy(
                    tenantId = tenant.id,
                    creatorId = creator.id,
                    dataType = DataType.METERS,
                    valueName = "meter-field-1",
                    displayName = "matching-1"
                )
            )
            dataSeriesRepository.save(
                dataSeriesPrototype.copy(
                    tenantId = tenant.id,
                    creatorId = creator.id,
                    dataType = DataType.EVENTS,
                    valueName = "event-field-1",
                    displayName = "matching-2",
                    reference = "my-series-2"
                )
            )
            dataSeriesRepository.save(
                dataSeriesPrototype.copy(
                    tenantId = tenant.id,
                    creatorId = creator.id,
                    dataType = DataType.METERS,
                    valueName = "meter-field-1",
                    displayName = "other-name",
                    reference = "my-series-3"
                )
            )
            assertThat(dataSeriesRepository.findAll().count()).isEqualTo(3)

            //when
            val pagedDataSeries = dataSeriesRepository.searchDataSeriesForDataNames(
                tenant = tenant.reference,
                username = creator.username,
                eventNames = listOf("event-field-1"),
                meterNames = listOf("meter-field-1"),
                filters = listOf("%matching%"),
                pageable = Pageable.from(0, 10, Sort.of(Sort.Order("display_name")))
            )

            //then
            assertThat(pagedDataSeries.totalSize).isEqualTo(2)
            assertThat(pagedDataSeries.content).hasSize(2)
        }

    @Test
    fun `should return all data series matching multiple meter names without filters`() =
        testDispatcherProvider.run {
            // given
            val tenant = tenantRepository.save(tenantPrototype.copy())
            val creator = userRepository.save(userPrototype.copy())
            val meter1 = dataSeriesRepository.save(
                dataSeriesPrototype.copy(
                    tenantId = tenant.id,
                    creatorId = creator.id,
                    dataType = DataType.METERS,
                    valueName = "cpu-usage",
                    displayName = "CPU Usage"
                )
            )
            val meter2 = dataSeriesRepository.save(
                dataSeriesPrototype.copy(
                    tenantId = tenant.id,
                    creatorId = creator.id,
                    dataType = DataType.METERS,
                    valueName = "memory-usage",
                    displayName = "Memory Usage",
                    reference = "my-series-2"
                )
            )
            val meter3 = dataSeriesRepository.save(
                dataSeriesPrototype.copy(
                    tenantId = tenant.id,
                    creatorId = creator.id,
                    dataType = DataType.METERS,
                    valueName = "disk-io",
                    displayName = "Disk IO",
                    reference = "my-series-3"
                )
            )
            dataSeriesRepository.save(
                dataSeriesPrototype.copy(
                    tenantId = tenant.id,
                    creatorId = creator.id,
                    dataType = DataType.METERS,
                    valueName = "network-latency",
                    displayName = "Network Latency",
                    reference = "my-series-4"
                )
            )
            assertThat(dataSeriesRepository.findAll().count()).isEqualTo(4)

            //when
            val dataSeriesEntities = dataSeriesRepository.searchDataSeriesForDataNames(
                tenant = tenant.reference,
                username = creator.username,
                eventNames = listOf("no-match"),
                meterNames = listOf("cpu-usage", "memory-usage", "disk-io"),
                pageable = Pageable.from(0, 10, Sort.of(Sort.Order("display_name")))
            ).content

            //then
            assertThat(dataSeriesEntities).all {
                hasSize(3)
                index(0).prop(DataSeriesEntity::id).isEqualTo(meter1.id)
                index(0).prop(DataSeriesEntity::valueName).isEqualTo("cpu-usage")
                index(1).prop(DataSeriesEntity::id).isEqualTo(meter3.id)
                index(1).prop(DataSeriesEntity::valueName).isEqualTo("disk-io")
                index(2).prop(DataSeriesEntity::id).isEqualTo(meter2.id)
                index(2).prop(DataSeriesEntity::valueName).isEqualTo("memory-usage")
            }
        }

    @Test
    fun `should return all data series matching multiple event names without filters`() =
        testDispatcherProvider.run {
            // given
            val tenant = tenantRepository.save(tenantPrototype.copy())
            val creator = userRepository.save(userPrototype.copy())
            val event1 = dataSeriesRepository.save(
                dataSeriesPrototype.copy(
                    tenantId = tenant.id,
                    creatorId = creator.id,
                    dataType = DataType.EVENTS,
                    valueName = "user-login",
                    displayName = "User Login"
                )
            )
            val event2 = dataSeriesRepository.save(
                dataSeriesPrototype.copy(
                    tenantId = tenant.id,
                    creatorId = creator.id,
                    dataType = DataType.EVENTS,
                    valueName = "user-logout",
                    displayName = "User Logout",
                    reference = "my-series-2"
                )
            )
            val event3 = dataSeriesRepository.save(
                dataSeriesPrototype.copy(
                    tenantId = tenant.id,
                    creatorId = creator.id,
                    dataType = DataType.EVENTS,
                    valueName = "page-view",
                    displayName = "Page View",
                    reference = "my-series-3"
                )
            )
            dataSeriesRepository.save(
                dataSeriesPrototype.copy(
                    tenantId = tenant.id,
                    creatorId = creator.id,
                    dataType = DataType.EVENTS,
                    valueName = "error-thrown",
                    displayName = "Error Thrown",
                    reference = "my-series-4"
                )
            )
            assertThat(dataSeriesRepository.findAll().count()).isEqualTo(4)

            //when
            val dataSeriesEntities = dataSeriesRepository.searchDataSeriesForDataNames(
                tenant = tenant.reference,
                username = creator.username,
                eventNames = listOf("user-login", "user-logout", "page-view"),
                meterNames = listOf("no-match"),
                pageable = Pageable.from(0, 10, Sort.of(Sort.Order("display_name")))
            ).content

            //then
            assertThat(dataSeriesEntities).all {
                hasSize(3)
                index(0).prop(DataSeriesEntity::id).isEqualTo(event3.id)
                index(0).prop(DataSeriesEntity::valueName).isEqualTo("page-view")
                index(1).prop(DataSeriesEntity::id).isEqualTo(event1.id)
                index(1).prop(DataSeriesEntity::valueName).isEqualTo("user-login")
                index(2).prop(DataSeriesEntity::id).isEqualTo(event2.id)
                index(2).prop(DataSeriesEntity::valueName).isEqualTo("user-logout")
            }
        }

    @Test
    fun `should return all data series matching multiple event and meter names combined without filters`() =
        testDispatcherProvider.run {
            // given
            val tenant = tenantRepository.save(tenantPrototype.copy())
            val creator = userRepository.save(userPrototype.copy())
            val meter1 = dataSeriesRepository.save(
                dataSeriesPrototype.copy(
                    tenantId = tenant.id,
                    creatorId = creator.id,
                    dataType = DataType.METERS,
                    valueName = "cpu-usage",
                    displayName = "CPU Usage"
                )
            )
            val meter2 = dataSeriesRepository.save(
                dataSeriesPrototype.copy(
                    tenantId = tenant.id,
                    creatorId = creator.id,
                    dataType = DataType.METERS,
                    valueName = "memory-usage",
                    displayName = "Memory Usage",
                    reference = "my-series-2"
                )
            )
            val event1 = dataSeriesRepository.save(
                dataSeriesPrototype.copy(
                    tenantId = tenant.id,
                    creatorId = creator.id,
                    dataType = DataType.EVENTS,
                    valueName = "user-login",
                    displayName = "User Login",
                    reference = "my-series-3"
                )
            )
            val event2 = dataSeriesRepository.save(
                dataSeriesPrototype.copy(
                    tenantId = tenant.id,
                    creatorId = creator.id,
                    dataType = DataType.EVENTS,
                    valueName = "page-view",
                    displayName = "Page View",
                    reference = "my-series-4"
                )
            )
            dataSeriesRepository.save(
                dataSeriesPrototype.copy(
                    tenantId = tenant.id,
                    creatorId = creator.id,
                    dataType = DataType.METERS,
                    valueName = "network-latency",
                    displayName = "Network Latency",
                    reference = "my-series-5"
                )
            )
            dataSeriesRepository.save(
                dataSeriesPrototype.copy(
                    tenantId = tenant.id,
                    creatorId = creator.id,
                    dataType = DataType.EVENTS,
                    valueName = "error-thrown",
                    displayName = "Error Thrown",
                    reference = "my-series-6"
                )
            )
            assertThat(dataSeriesRepository.findAll().count()).isEqualTo(6)

            //when
            val dataSeriesEntities = dataSeriesRepository.searchDataSeriesForDataNames(
                tenant = tenant.reference,
                username = creator.username,
                eventNames = listOf("user-login", "page-view"),
                meterNames = listOf("cpu-usage", "memory-usage"),
                pageable = Pageable.from(0, 10, Sort.of(Sort.Order("display_name")))
            ).content

            //then
            assertThat(dataSeriesEntities).all {
                hasSize(4)
                index(0).prop(DataSeriesEntity::id).isEqualTo(meter1.id)
                index(0).prop(DataSeriesEntity::dataType).isEqualTo(DataType.METERS)
                index(0).prop(DataSeriesEntity::valueName).isEqualTo("cpu-usage")
                index(1).prop(DataSeriesEntity::id).isEqualTo(meter2.id)
                index(1).prop(DataSeriesEntity::dataType).isEqualTo(DataType.METERS)
                index(1).prop(DataSeriesEntity::valueName).isEqualTo("memory-usage")
                index(2).prop(DataSeriesEntity::id).isEqualTo(event2.id)
                index(2).prop(DataSeriesEntity::dataType).isEqualTo(DataType.EVENTS)
                index(2).prop(DataSeriesEntity::valueName).isEqualTo("page-view")
                index(3).prop(DataSeriesEntity::id).isEqualTo(event1.id)
                index(3).prop(DataSeriesEntity::dataType).isEqualTo(DataType.EVENTS)
                index(3).prop(DataSeriesEntity::valueName).isEqualTo("user-login")
            }
        }

    @Test
    fun `should return multiple data series per field name when several share the same field name without filters`() =
        testDispatcherProvider.run {
            // given
            val tenant = tenantRepository.save(tenantPrototype.copy())
            val creator = userRepository.save(userPrototype.copy())
            val anotherCreator = userRepository.save(userPrototype.copy(username = "another-user"))
            val meterA1 = dataSeriesRepository.save(
                dataSeriesPrototype.copy(
                    tenantId = tenant.id,
                    creatorId = creator.id,
                    dataType = DataType.METERS,
                    valueName = "cpu-usage",
                    displayName = "CPU Avg",
                    aggregationOperation = QueryAggregationOperator.AVERAGE
                )
            )
            val meterA2 = dataSeriesRepository.save(
                dataSeriesPrototype.copy(
                    tenantId = tenant.id,
                    creatorId = anotherCreator.id,
                    dataType = DataType.METERS,
                    valueName = "cpu-usage",
                    displayName = "CPU Max",
                    reference = "my-series-2",
                    aggregationOperation = QueryAggregationOperator.MAX,
                    sharingMode = SharingMode.WRITE
                )
            )
            val eventB1 = dataSeriesRepository.save(
                dataSeriesPrototype.copy(
                    tenantId = tenant.id,
                    creatorId = creator.id,
                    dataType = DataType.EVENTS,
                    valueName = "user-login",
                    displayName = "Login Count",
                    reference = "my-series-3"
                )
            )
            val eventB2 = dataSeriesRepository.save(
                dataSeriesPrototype.copy(
                    tenantId = tenant.id,
                    creatorId = anotherCreator.id,
                    dataType = DataType.EVENTS,
                    valueName = "user-login",
                    displayName = "Login Rate",
                    reference = "my-series-4",
                    sharingMode = SharingMode.READONLY
                )
            )
            assertThat(dataSeriesRepository.findAll().count()).isEqualTo(4)

            //when
            val dataSeriesEntities = dataSeriesRepository.searchDataSeriesForDataNames(
                tenant = tenant.reference,
                username = creator.username,
                eventNames = listOf("user-login"),
                meterNames = listOf("cpu-usage"),
                pageable = Pageable.from(0, 10, Sort.of(Sort.Order("display_name")))
            ).content

            //then
            assertThat(dataSeriesEntities).all {
                hasSize(4)
                index(0).prop(DataSeriesEntity::id).isEqualTo(meterA1.id)
                index(0).prop(DataSeriesEntity::valueName).isEqualTo("cpu-usage")
                index(1).prop(DataSeriesEntity::id).isEqualTo(meterA2.id)
                index(1).prop(DataSeriesEntity::valueName).isEqualTo("cpu-usage")
                index(2).prop(DataSeriesEntity::id).isEqualTo(eventB1.id)
                index(2).prop(DataSeriesEntity::valueName).isEqualTo("user-login")
                index(3).prop(DataSeriesEntity::id).isEqualTo(eventB2.id)
                index(3).prop(DataSeriesEntity::valueName).isEqualTo("user-login")
            }
        }

    @Test
    fun `should return all data series matching multiple meter names with filters`() =
        testDispatcherProvider.run {
            // given
            val tenant = tenantRepository.save(tenantPrototype.copy())
            val creator = userRepository.save(userPrototype.copy())
            val meter1 = dataSeriesRepository.save(
                dataSeriesPrototype.copy(
                    tenantId = tenant.id,
                    creatorId = creator.id,
                    dataType = DataType.METERS,
                    valueName = "cpu-usage",
                    displayName = "CPU Usage"
                )
            )
            val meter2 = dataSeriesRepository.save(
                dataSeriesPrototype.copy(
                    tenantId = tenant.id,
                    creatorId = creator.id,
                    dataType = DataType.METERS,
                    valueName = "memory-usage",
                    displayName = "Memory Usage",
                    reference = "my-series-2"
                )
            )
            dataSeriesRepository.save(
                dataSeriesPrototype.copy(
                    tenantId = tenant.id,
                    creatorId = creator.id,
                    dataType = DataType.METERS,
                    valueName = "disk-io",
                    displayName = "Disk IO",
                    reference = "my-series-3"
                )
            )
            assertThat(dataSeriesRepository.findAll().count()).isEqualTo(3)

            //when
            val dataSeriesEntities = dataSeriesRepository.searchDataSeriesForDataNames(
                tenant = tenant.reference,
                username = creator.username,
                eventNames = listOf("no-match"),
                meterNames = listOf("cpu-usage", "memory-usage", "disk-io"),
                filters = listOf("%Usage%"),
                pageable = Pageable.from(0, 10, Sort.of(Sort.Order("display_name")))
            ).content

            //then
            assertThat(dataSeriesEntities).all {
                hasSize(2)
                index(0).prop(DataSeriesEntity::id).isEqualTo(meter1.id)
                index(0).prop(DataSeriesEntity::valueName).isEqualTo("cpu-usage")
                index(1).prop(DataSeriesEntity::id).isEqualTo(meter2.id)
                index(1).prop(DataSeriesEntity::valueName).isEqualTo("memory-usage")
            }
        }

    @Test
    fun `should return all data series matching multiple event and meter names combined with filters`() =
        testDispatcherProvider.run {
            // given
            val tenant = tenantRepository.save(tenantPrototype.copy())
            val creator = userRepository.save(userPrototype.copy())
            val meter1 = dataSeriesRepository.save(
                dataSeriesPrototype.copy(
                    tenantId = tenant.id,
                    creatorId = creator.id,
                    dataType = DataType.METERS,
                    valueName = "cpu-usage",
                    displayName = "CPU Usage"
                )
            )
            val meter2 = dataSeriesRepository.save(
                dataSeriesPrototype.copy(
                    tenantId = tenant.id,
                    creatorId = creator.id,
                    dataType = DataType.METERS,
                    valueName = "memory-usage",
                    displayName = "Memory Usage",
                    reference = "my-series-2"
                )
            )
            val event1 = dataSeriesRepository.save(
                dataSeriesPrototype.copy(
                    tenantId = tenant.id,
                    creatorId = creator.id,
                    dataType = DataType.EVENTS,
                    valueName = "user-login",
                    displayName = "User Login",
                    reference = "my-series-3"
                )
            )
            dataSeriesRepository.save(
                dataSeriesPrototype.copy(
                    tenantId = tenant.id,
                    creatorId = creator.id,
                    dataType = DataType.EVENTS,
                    valueName = "page-view",
                    displayName = "Page View",
                    reference = "my-series-4"
                )
            )
            dataSeriesRepository.save(
                dataSeriesPrototype.copy(
                    tenantId = tenant.id,
                    creatorId = creator.id,
                    dataType = DataType.METERS,
                    valueName = "network-latency",
                    displayName = "Network Latency",
                    reference = "my-series-5"
                )
            )
            assertThat(dataSeriesRepository.findAll().count()).isEqualTo(5)

            //when
            val dataSeriesEntities = dataSeriesRepository.searchDataSeriesForDataNames(
                tenant = tenant.reference,
                username = creator.username,
                eventNames = listOf("user-login", "page-view"),
                meterNames = listOf("cpu-usage", "memory-usage"),
                filters = listOf("%Usage%", "%Login%"),
                pageable = Pageable.from(0, 10, Sort.of(Sort.Order("display_name")))
            ).content

            //then
            assertThat(dataSeriesEntities).all {
                hasSize(3)
                index(0).prop(DataSeriesEntity::id).isEqualTo(meter1.id)
                index(0).prop(DataSeriesEntity::dataType).isEqualTo(DataType.METERS)
                index(0).prop(DataSeriesEntity::valueName).isEqualTo("cpu-usage")
                index(1).prop(DataSeriesEntity::id).isEqualTo(meter2.id)
                index(1).prop(DataSeriesEntity::dataType).isEqualTo(DataType.METERS)
                index(1).prop(DataSeriesEntity::valueName).isEqualTo("memory-usage")
                index(2).prop(DataSeriesEntity::id).isEqualTo(event1.id)
                index(2).prop(DataSeriesEntity::dataType).isEqualTo(DataType.EVENTS)
                index(2).prop(DataSeriesEntity::valueName).isEqualTo("user-login")
            }
        }

    @Test
    fun `should return multiple data series per field name when several share the same field name with filters`() =
        testDispatcherProvider.run {
            // given
            val tenant = tenantRepository.save(tenantPrototype.copy())
            val creator = userRepository.save(userPrototype.copy())
            val anotherCreator = userRepository.save(userPrototype.copy(username = "another-user"))
            val meterA1 = dataSeriesRepository.save(
                dataSeriesPrototype.copy(
                    tenantId = tenant.id,
                    creatorId = creator.id,
                    dataType = DataType.METERS,
                    valueName = "cpu-usage",
                    displayName = "CPU Avg",
                    aggregationOperation = QueryAggregationOperator.AVERAGE
                )
            )
            val meterA2 = dataSeriesRepository.save(
                dataSeriesPrototype.copy(
                    tenantId = tenant.id,
                    creatorId = anotherCreator.id,
                    dataType = DataType.METERS,
                    valueName = "cpu-usage",
                    displayName = "CPU Max",
                    reference = "my-series-2",
                    aggregationOperation = QueryAggregationOperator.MAX,
                    sharingMode = SharingMode.WRITE
                )
            )
            val eventB1 = dataSeriesRepository.save(
                dataSeriesPrototype.copy(
                    tenantId = tenant.id,
                    creatorId = creator.id,
                    dataType = DataType.EVENTS,
                    valueName = "user-login",
                    displayName = "Login Count",
                    reference = "my-series-3"
                )
            )
            dataSeriesRepository.save(
                dataSeriesPrototype.copy(
                    tenantId = tenant.id,
                    creatorId = anotherCreator.id,
                    dataType = DataType.EVENTS,
                    valueName = "user-login",
                    displayName = "Login Rate",
                    reference = "my-series-4",
                    sharingMode = SharingMode.READONLY
                )
            )
            assertThat(dataSeriesRepository.findAll().count()).isEqualTo(4)

            //when
            val dataSeriesEntities = dataSeriesRepository.searchDataSeriesForDataNames(
                tenant = tenant.reference,
                username = creator.username,
                eventNames = listOf("user-login"),
                meterNames = listOf("cpu-usage"),
                filters = listOf("%CPU%", "%Count%"),
                pageable = Pageable.from(0, 10, Sort.of(Sort.Order("display_name")))
            ).content

            //then
            assertThat(dataSeriesEntities).all {
                hasSize(3)
                index(0).prop(DataSeriesEntity::id).isEqualTo(meterA1.id)
                index(0).prop(DataSeriesEntity::valueName).isEqualTo("cpu-usage")
                index(0).prop(DataSeriesEntity::displayName).isEqualTo("CPU Avg")
                index(1).prop(DataSeriesEntity::id).isEqualTo(meterA2.id)
                index(1).prop(DataSeriesEntity::valueName).isEqualTo("cpu-usage")
                index(1).prop(DataSeriesEntity::displayName).isEqualTo("CPU Max")
                index(2).prop(DataSeriesEntity::id).isEqualTo(eventB1.id)
                index(2).prop(DataSeriesEntity::valueName).isEqualTo("user-login")
                index(2).prop(DataSeriesEntity::displayName).isEqualTo("Login Count")
            }
        }

    @Test
    fun `should return only the meter when event and meter share the same field name but only meterNames contains it without filters`() =
        testDispatcherProvider.run {
            // given
            val tenant = tenantRepository.save(tenantPrototype.copy())
            val creator = userRepository.save(userPrototype.copy())
            val meterSeries = dataSeriesRepository.save(
                dataSeriesPrototype.copy(
                    tenantId = tenant.id,
                    creatorId = creator.id,
                    dataType = DataType.METERS,
                    valueName = "shared-name"
                )
            )
            val eventSeries = dataSeriesRepository.save(
                dataSeriesPrototype.copy(
                    tenantId = tenant.id,
                    creatorId = creator.id,
                    dataType = DataType.EVENTS,
                    valueName = "shared-name",
                    displayName = "my-name-2",
                    reference = "my-series-2"
                )
            )
            assertThat(dataSeriesRepository.findAll().count()).isEqualTo(2)

            //when
            val dataSeriesEntities = dataSeriesRepository.searchDataSeriesForDataNames(
                tenant = tenant.reference,
                username = creator.username,
                eventNames = listOf("no-match"),
                meterNames = listOf("shared-name"),
                pageable = Pageable.from(0, 10, Sort.of(Sort.Order("display_name")))
            ).content

            //then
            assertThat(dataSeriesEntities).all {
                hasSize(1)
                index(0).prop(DataSeriesEntity::id).isEqualTo(meterSeries.id)
                index(0).prop(DataSeriesEntity::dataType).isEqualTo(DataType.METERS)
            }
            assertThat(dataSeriesEntities).doesNotContain(eventSeries)
        }

    @Test
    fun `should return only the event when event and meter share the same field name but only eventNames contains it without filters`() =
        testDispatcherProvider.run {
            // given
            val tenant = tenantRepository.save(tenantPrototype.copy())
            val creator = userRepository.save(userPrototype.copy())
            val meterSeries = dataSeriesRepository.save(
                dataSeriesPrototype.copy(
                    tenantId = tenant.id,
                    creatorId = creator.id,
                    dataType = DataType.METERS,
                    valueName = "shared-name"
                )
            )
            val eventSeries = dataSeriesRepository.save(
                dataSeriesPrototype.copy(
                    tenantId = tenant.id,
                    creatorId = creator.id,
                    dataType = DataType.EVENTS,
                    valueName = "shared-name",
                    displayName = "my-name-2",
                    reference = "my-series-2"
                )
            )
            assertThat(dataSeriesRepository.findAll().count()).isEqualTo(2)

            //when
            val dataSeriesEntities = dataSeriesRepository.searchDataSeriesForDataNames(
                tenant = tenant.reference,
                username = creator.username,
                eventNames = listOf("shared-name"),
                meterNames = listOf("no-match"),
                pageable = Pageable.from(0, 10, Sort.of(Sort.Order("display_name")))
            ).content

            //then
            assertThat(dataSeriesEntities).all {
                hasSize(1)
                index(0).prop(DataSeriesEntity::id).isEqualTo(eventSeries.id)
                index(0).prop(DataSeriesEntity::dataType).isEqualTo(DataType.EVENTS)
            }
            assertThat(dataSeriesEntities).doesNotContain(meterSeries)
        }

    @Test
    fun `should return both event and meter when they share the same field name and both name lists contain it without filters`() =
        testDispatcherProvider.run {
            // given
            val tenant = tenantRepository.save(tenantPrototype.copy())
            val creator = userRepository.save(userPrototype.copy())
            val meterSeries = dataSeriesRepository.save(
                dataSeriesPrototype.copy(
                    tenantId = tenant.id,
                    creatorId = creator.id,
                    dataType = DataType.METERS,
                    valueName = "shared-name"
                )
            )
            val eventSeries = dataSeriesRepository.save(
                dataSeriesPrototype.copy(
                    tenantId = tenant.id,
                    creatorId = creator.id,
                    dataType = DataType.EVENTS,
                    valueName = "shared-name",
                    displayName = "my-name-2",
                    reference = "my-series-2"
                )
            )
            assertThat(dataSeriesRepository.findAll().count()).isEqualTo(2)

            //when
            val dataSeriesEntities = dataSeriesRepository.searchDataSeriesForDataNames(
                tenant = tenant.reference,
                username = creator.username,
                eventNames = listOf("shared-name"),
                meterNames = listOf("shared-name"),
                pageable = Pageable.from(0, 10, Sort.of(Sort.Order("display_name")))
            ).content

            //then
            assertThat(dataSeriesEntities).all {
                hasSize(2)
                index(0).prop(DataSeriesEntity::id).isEqualTo(meterSeries.id)
                index(0).prop(DataSeriesEntity::dataType).isEqualTo(DataType.METERS)
                index(1).prop(DataSeriesEntity::id).isEqualTo(eventSeries.id)
                index(1).prop(DataSeriesEntity::dataType).isEqualTo(DataType.EVENTS)
            }
        }

    @Test
    fun `should return neither when event and meter share the same field name but the name is in the wrong list without filters`() =
        testDispatcherProvider.run {
            // given
            val tenant = tenantRepository.save(tenantPrototype.copy())
            val creator = userRepository.save(userPrototype.copy())
            dataSeriesRepository.save(
                dataSeriesPrototype.copy(
                    tenantId = tenant.id,
                    creatorId = creator.id,
                    dataType = DataType.METERS,
                    valueName = "meter-only-name"
                )
            )
            dataSeriesRepository.save(
                dataSeriesPrototype.copy(
                    tenantId = tenant.id,
                    creatorId = creator.id,
                    dataType = DataType.EVENTS,
                    valueName = "event-only-name",
                    displayName = "my-name-2",
                    reference = "my-series-2"
                )
            )
            assertThat(dataSeriesRepository.findAll().count()).isEqualTo(2)

            //when - event name in meterNames and meter name in eventNames (swapped)
            val dataSeriesEntities = dataSeriesRepository.searchDataSeriesForDataNames(
                tenant = tenant.reference,
                username = creator.username,
                eventNames = listOf("meter-only-name"),
                meterNames = listOf("event-only-name"),
                pageable = Pageable.from(0, 10, Sort.of(Sort.Order("display_name")))
            ).content

            //then
            assertThat(dataSeriesEntities).isEmpty()
        }

    @Test
    fun `should return only the meter when event and meter share the same field name but only meterNames contains it with filters`() =
        testDispatcherProvider.run {
            // given
            val tenant = tenantRepository.save(tenantPrototype.copy())
            val creator = userRepository.save(userPrototype.copy())
            val meterSeries = dataSeriesRepository.save(
                dataSeriesPrototype.copy(
                    tenantId = tenant.id,
                    creatorId = creator.id,
                    dataType = DataType.METERS,
                    valueName = "shared-name",
                    displayName = "matching-meter"
                )
            )
            val eventSeries = dataSeriesRepository.save(
                dataSeriesPrototype.copy(
                    tenantId = tenant.id,
                    creatorId = creator.id,
                    dataType = DataType.EVENTS,
                    valueName = "shared-name",
                    displayName = "matching-event",
                    reference = "my-series-2"
                )
            )
            assertThat(dataSeriesRepository.findAll().count()).isEqualTo(2)

            //when
            val dataSeriesEntities = dataSeriesRepository.searchDataSeriesForDataNames(
                tenant = tenant.reference,
                username = creator.username,
                eventNames = listOf("no-match"),
                meterNames = listOf("shared-name"),
                filters = listOf("%matching%"),
                pageable = Pageable.from(0, 10, Sort.of(Sort.Order("display_name")))
            ).content

            //then
            assertThat(dataSeriesEntities).all {
                hasSize(1)
                index(0).prop(DataSeriesEntity::id).isEqualTo(meterSeries.id)
                index(0).prop(DataSeriesEntity::dataType).isEqualTo(DataType.METERS)
            }
            assertThat(dataSeriesEntities).doesNotContain(eventSeries)
        }

    @Test
    fun `should return only the event when event and meter share the same field name but only eventNames contains it with filters`() =
        testDispatcherProvider.run {
            // given
            val tenant = tenantRepository.save(tenantPrototype.copy())
            val creator = userRepository.save(userPrototype.copy())
            val meterSeries = dataSeriesRepository.save(
                dataSeriesPrototype.copy(
                    tenantId = tenant.id,
                    creatorId = creator.id,
                    dataType = DataType.METERS,
                    valueName = "shared-name",
                    displayName = "matching-meter"
                )
            )
            val eventSeries = dataSeriesRepository.save(
                dataSeriesPrototype.copy(
                    tenantId = tenant.id,
                    creatorId = creator.id,
                    dataType = DataType.EVENTS,
                    valueName = "shared-name",
                    displayName = "matching-event",
                    reference = "my-series-2"
                )
            )
            assertThat(dataSeriesRepository.findAll().count()).isEqualTo(2)

            //when
            val dataSeriesEntities = dataSeriesRepository.searchDataSeriesForDataNames(
                tenant = tenant.reference,
                username = creator.username,
                eventNames = listOf("shared-name"),
                meterNames = listOf("no-match"),
                filters = listOf("%matching%"),
                pageable = Pageable.from(0, 10, Sort.of(Sort.Order("display_name")))
            ).content

            //then
            assertThat(dataSeriesEntities).all {
                hasSize(1)
                index(0).prop(DataSeriesEntity::id).isEqualTo(eventSeries.id)
                index(0).prop(DataSeriesEntity::dataType).isEqualTo(DataType.EVENTS)
            }
            assertThat(dataSeriesEntities).doesNotContain(meterSeries)
        }

    @Test
    fun `should return both event and meter when they share the same field name and both name lists contain it with filters`() =
        testDispatcherProvider.run {
            // given
            val tenant = tenantRepository.save(tenantPrototype.copy())
            val creator = userRepository.save(userPrototype.copy())
            val meterSeries = dataSeriesRepository.save(
                dataSeriesPrototype.copy(
                    tenantId = tenant.id,
                    creatorId = creator.id,
                    dataType = DataType.METERS,
                    valueName = "shared-name",
                    displayName = "matching-meter"
                )
            )
            val eventSeries = dataSeriesRepository.save(
                dataSeriesPrototype.copy(
                    tenantId = tenant.id,
                    creatorId = creator.id,
                    dataType = DataType.EVENTS,
                    valueName = "shared-name",
                    displayName = "matching-event",
                    reference = "my-series-2"
                )
            )
            assertThat(dataSeriesRepository.findAll().count()).isEqualTo(2)

            //when
            val dataSeriesEntities = dataSeriesRepository.searchDataSeriesForDataNames(
                tenant = tenant.reference,
                username = creator.username,
                eventNames = listOf("shared-name"),
                meterNames = listOf("shared-name"),
                filters = listOf("%matching%"),
                pageable = Pageable.from(0, 10, Sort.of(Sort.Order("display_name")))
            ).content

            //then
            assertThat(dataSeriesEntities).all {
                hasSize(2)
                index(0).prop(DataSeriesEntity::id).isEqualTo(eventSeries.id)
                index(0).prop(DataSeriesEntity::dataType).isEqualTo(DataType.EVENTS)
                index(1).prop(DataSeriesEntity::id).isEqualTo(meterSeries.id)
                index(1).prop(DataSeriesEntity::dataType).isEqualTo(DataType.METERS)
            }
        }

    @Test
    fun `should return neither when event and meter share the same field name but the name is in the wrong list with filters`() =
        testDispatcherProvider.run {
            // given
            val tenant = tenantRepository.save(tenantPrototype.copy())
            val creator = userRepository.save(userPrototype.copy())
            dataSeriesRepository.save(
                dataSeriesPrototype.copy(
                    tenantId = tenant.id,
                    creatorId = creator.id,
                    dataType = DataType.METERS,
                    valueName = "meter-only-name",
                    displayName = "matching-meter"
                )
            )
            dataSeriesRepository.save(
                dataSeriesPrototype.copy(
                    tenantId = tenant.id,
                    creatorId = creator.id,
                    dataType = DataType.EVENTS,
                    valueName = "event-only-name",
                    displayName = "matching-event",
                    reference = "my-series-2"
                )
            )
            assertThat(dataSeriesRepository.findAll().count()).isEqualTo(2)

            //when - event name in meterNames and meter name in eventNames (swapped)
            val dataSeriesEntities = dataSeriesRepository.searchDataSeriesForDataNames(
                tenant = tenant.reference,
                username = creator.username,
                eventNames = listOf("meter-only-name"),
                meterNames = listOf("event-only-name"),
                filters = listOf("%matching%"),
                pageable = Pageable.from(0, 10, Sort.of(Sort.Order("display_name")))
            ).content

            //then
            assertThat(dataSeriesEntities).isEmpty()
        }

    @Test
    fun `should delete the dataSeries by their references`() = testDispatcherProvider.run {
        //given
        val tenant = tenantRepository.save(tenantPrototype)
        val creator = userRepository.save(userPrototype)
        userRepository.save(
            userPrototype.copy(
                username = "default-user",
                displayName = "Default test user for test"
            )
        )
        dataSeriesRepository.save(
            dataSeriesPrototype.copy(
                tenantId = tenant.id,
                creatorId = creator.id,
                color = "red",
                sharingMode = SharingMode.WRITE
            )
        )
        val series3 = dataSeriesRepository.save(
            dataSeriesPrototype.copy(
                tenantId = tenant.id,
                creatorId = creator.id,
                color = "green",
                displayName = "my-green-name",
                reference = "my-series-3",
                sharingMode = SharingMode.NONE
            )
        )
        dataSeriesRepository.save(
            dataSeriesPrototype.copy(
                tenantId = tenant.id,
                creatorId = creator.id,
                color = "yellow",
                displayName = "my-yellow-name",
                reference = "my-series-6",
                sharingMode = SharingMode.WRITE
            )
        )
        assertThat(dataSeriesRepository.findAll().count()).isEqualTo(3)

        //when
        dataSeriesRepository.deleteAllByReference(
            listOf(
                "my-series",
                "my-series-6"
            )
        )

        //then
        assertThat(dataSeriesRepository.findAll()).transform { it.toList() }.all {
            hasSize(1)
            index(0).prop(DataSeriesEntity::id).isEqualTo(series3.id)
        }
    }
}