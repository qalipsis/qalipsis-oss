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
import io.micronaut.data.model.Page
import io.micronaut.data.model.Pageable
import io.micronaut.data.model.Sort
import io.micronaut.http.HttpStatus
import io.micronaut.http.exceptions.HttpStatusException
import io.qalipsis.api.Executors
import io.qalipsis.api.lang.IdGenerator
import io.qalipsis.api.lang.supplyUnless
import io.qalipsis.api.logging.LoggerHelper.logger
import io.qalipsis.api.query.QueryAggregationOperator
import io.qalipsis.api.query.QueryClause
import io.qalipsis.api.query.QueryClauseOperator.IS
import io.qalipsis.api.query.QueryDescription
import io.qalipsis.core.configuration.ExecutionEnvironments
import io.qalipsis.core.head.jdbc.entity.DataSeriesEntity
import io.qalipsis.core.head.jdbc.repository.DataSeriesRepository
import io.qalipsis.core.head.model.DataSeries
import io.qalipsis.core.head.model.DataSeriesCreationRequest
import io.qalipsis.core.head.model.DataSeriesFilter
import io.qalipsis.core.head.model.DataSeriesPatch
import io.qalipsis.core.head.security.TenantProvider
import io.qalipsis.core.head.security.UserProvider
import io.qalipsis.core.head.utils.SortingUtil
import io.qalipsis.core.head.utils.SqlFilterUtils.formatsFilters
import jakarta.inject.Named
import jakarta.inject.Singleton
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import io.qalipsis.api.query.Page as QalipsisPage

/**
 * Default implementation of [DataSeriesService] interface.
 *
 * @author Palina Bril
 */
@Singleton
@Requires(notEnv = [ExecutionEnvironments.TRANSIENT])
class DataSeriesServiceImpl(
    private val dataSeriesRepository: DataSeriesRepository,
    private val tenantProvider: TenantProvider,
    private val userProvider: UserProvider,
    private val idGenerator: IdGenerator,
    private val dataProvider: DataProvider,
    @Named(Executors.BACKGROUND_EXECUTOR_NAME) private val backgroundScope: CoroutineScope,
) : DataSeriesService {

    override suspend fun get(tenant: String, username: String, reference: String): DataSeries {
        val dataSeriesEntity = dataSeriesRepository.findByTenantAndReference(tenant = tenant, reference = reference)
        val creatorName = userProvider.findUsernameById(dataSeriesEntity.creatorId) ?: ""
        if (username != creatorName && dataSeriesEntity.sharingMode == SharingMode.NONE) {
            throw HttpStatusException(HttpStatus.FORBIDDEN, "You do not have the permission to use this data series")
        }
        return DataSeries(dataSeriesEntity, creatorName)
    }

    override suspend fun create(tenant: String, creator: String, dataSeries: DataSeriesCreationRequest): DataSeries {
        require(!dataSeriesRepository.existsByTenantReferenceAndDisplayNameAndIdNot(tenant, dataSeries.displayName)) {
            "A data series named ${dataSeries.displayName} already exists in your organization"
        }
        // Meters are not aggregated; the operation is null for meters.
        val aggregationOperation: QueryAggregationOperator? = supplyUnless(dataSeries.dataType == DataType.METERS) {
            dataSeries.aggregationOperation ?: QueryAggregationOperator.COUNT
        }
        require(dataSeries.dataType == DataType.METERS || aggregationOperation == QueryAggregationOperator.COUNT || !dataSeries.fieldName.isNullOrBlank()) {
            "The field name should be set when the aggregation is not count"
        }
        val createdDataSeries = dataSeriesRepository.save(
            DataSeriesEntity(
                reference = idGenerator.short(),
                tenantId = tenantProvider.findIdByReference(tenant),
                creatorId = requireNotNull(userProvider.findIdByUsername(creator)),
                displayName = dataSeries.displayName,
                sharingMode = dataSeries.sharingMode ?: SharingMode.READONLY,
                dataType = dataSeries.dataType,
                valueName = dataSeries.valueName,
                color = dataSeries.color?.uppercase(),
                filters = dataSeries.filters.map { it.toEntity() },
                fieldName = dataSeries.fieldName,
                aggregationOperation = aggregationOperation,
                timeframeUnitMs = dataSeries.timeframeUnit?.toMillis(),
                displayFormat = dataSeries.displayFormat,
                query = dataProvider.createQuery(
                    tenant, dataSeries.dataType, QueryDescription(
                        filters = convertFilters(tenant, dataSeries.dataType, dataSeries.valueName, dataSeries.filters),
                        fieldName = dataSeries.fieldName,
                        aggregationOperation = aggregationOperation ?: QueryAggregationOperator.COUNT,
                        timeframeUnit = dataSeries.timeframeUnit
                    )
                ).takeUnless(String::isNullOrBlank),
                colorOpacity = dataSeries.colorOpacity
            )
        )
        return DataSeries(createdDataSeries, creator)
    }

    /**
     * Converts the filters of a data series into query clauses: a filter on a field known by the data provider for
     * the [valueName] is kept as a field clause, any other filter applies to a tag and is prefixed with [TAG_PREFIX],
     * unless already prefixed.
     */
    private suspend fun convertFilters(
        tenant: String,
        dataType: DataType,
        valueName: String,
        filters: Collection<DataSeriesFilter>,
    ): Collection<QueryClause> {
        val fieldNames = if (filters.isEmpty()) {
            emptySet()
        } else {
            dataProvider.listFields(tenant, dataType, valueName).mapTo(mutableSetOf()) { it.name }
        }
        return filters.map { QueryClause(toClauseName(it.name, fieldNames), it.operator, it.value) } +
                QueryClause("name", IS, valueName)
    }

    private fun toClauseName(filterName: String, fieldNames: Set<String>): String =
        if (filterName in fieldNames || TAG_PREFIXES.any(filterName::startsWith)) filterName else "$TAG_PREFIX$filterName"

    override suspend fun update(
        tenant: String,
        username: String,
        reference: String,
        patches: Collection<DataSeriesPatch>,
    ): DataSeries {
        val dataSeriesEntity = dataSeriesRepository.findByTenantAndReference(tenant, reference)
        val creatorName = userProvider.findUsernameById(dataSeriesEntity.creatorId) ?: ""
        if (username != creatorName && dataSeriesEntity.sharingMode != SharingMode.WRITE) {
            throw HttpStatusException(HttpStatus.FORBIDDEN, "You do not have the permission to update this data series")
        }
        val dataSeriesWasUpdated = patches.map { it.apply(dataSeriesEntity) }.any { it }
        // Meters are not aggregated; ensure the stored operation stays null regardless of patches.
        if (dataSeriesEntity.dataType == DataType.METERS) {
            dataSeriesEntity.aggregationOperation = null
        }
        val updatedDataSeries = if (dataSeriesWasUpdated) {
            dataSeriesEntity.query = dataProvider.createQuery(
                tenant, dataSeriesEntity.dataType, QueryDescription(
                    filters = convertFilters(
                        tenant,
                        dataSeriesEntity.dataType,
                        dataSeriesEntity.valueName,
                        dataSeriesEntity.filters.map { it.toModel() }
                    ),
                    fieldName = dataSeriesEntity.fieldName,
                    aggregationOperation = dataSeriesEntity.aggregationOperation ?: QueryAggregationOperator.COUNT,
                    timeframeUnit = dataSeriesEntity.timeframeUnitAsDuration
                )
            ).takeUnless(String::isNullOrBlank)

            require(
                !dataSeriesRepository.existsByTenantReferenceAndDisplayNameAndIdNot(
                    tenant,
                    dataSeriesEntity.displayName,
                    dataSeriesEntity.id
                )
            ) {
                "A data series named ${dataSeriesEntity.displayName} already exists in your organization"
            }
            dataSeriesRepository.update(dataSeriesEntity)
        } else {
            dataSeriesEntity
        }
        return DataSeries(updatedDataSeries, creatorName)
    }

    override suspend fun delete(tenant: String, username: String, references: Set<String>) {
        val deletableDataSeriesReferences = dataSeriesRepository.findAllUpdatableReferencesByTenantAndReferences(tenant, references, username)
        if ((references - deletableDataSeriesReferences.toSet()).isNotEmpty()) {
            throw HttpStatusException(HttpStatus.FORBIDDEN, "You do not have the permission to delete this data series")
        }
        dataSeriesRepository.deleteAllByReference(references)
    }

    override suspend fun searchDataSeries(
        tenant: String,
        username: String,
        campaignKey: String?,
        filters: Collection<String>,
        sort: String?,
        page: Int,
        size: Int
    ): QalipsisPage<DataSeries> {
        val sorting = sort?.let { SortingUtil.sort(DataSeriesEntity::class, it) }
            ?: Sort.of(Sort.Order(DataSeriesEntity::displayName.name))
        val pageable = Pageable.from(page, size, SortingUtil.columnNames(sorting, "data_series_entity_"))

        val dataSeriesEntityPage = if (campaignKey?.isNotBlank() == true) {
            // If a campaign key is provided, search for data series related to events or meters recorded on the campaign.
            val eventNames = mutableSetOf<String>()
            val meterNames = mutableSetOf<String>()
            val eventNamesSearch = backgroundScope.launch {
                eventNames += dataProvider.searchNames(tenant, DataType.EVENTS, campaignKey, emptyList(), 10000)
            }
            val meterNamesSearch = backgroundScope.launch {
                meterNames += dataProvider.searchNames(tenant, DataType.METERS, campaignKey, emptyList(), 10000)
            }
            eventNamesSearch.join()
            meterNamesSearch.join()

            if (filters.isNotEmpty()) {
                dataSeriesRepository.searchDataSeriesForDataNames(
                    tenant = tenant,
                    username = username,
                    eventNames = eventNames,
                    meterNames = meterNames,
                    filters = filters.formatsFilters(),
                    pageable = pageable
                )
            } else {
                dataSeriesRepository.searchDataSeriesForDataNames(
                    tenant = tenant,
                    username = username,
                    eventNames = eventNames,
                    meterNames = meterNames,
                    pageable = pageable
                )
            }
        } else if (filters.isNotEmpty()) {
            dataSeriesRepository.searchDataSeries(
                tenant = tenant,
                username = username,
                filters = filters.formatsFilters(),
                pageable = pageable
            )
        } else {
            dataSeriesRepository.searchDataSeries(tenant = tenant, username = username, pageable = pageable)
        }
        val creatorsIds = dataSeriesEntityPage.content.map { it.creatorId }.toSet()
        val creatorsNamesByIds = if (creatorsIds.isNotEmpty()) {
            userProvider.findIdAndDisplayNameByIdIn(creatorsIds).associate { it.id to it.displayName }
        } else {
            emptyMap()
        }
        return QalipsisPage(
            page = dataSeriesEntityPage.pageNumber,
            totalPages = dataSeriesEntityPage.totalPages,
            totalElements = dataSeriesEntityPage.totalSize,
            elements = dataSeriesEntityPage.content.map { it.toModel(creatorsNamesByIds[it.creatorId] ?: "") }
        )
    }

    override suspend fun refresh() {
        backgroundScope.launch {
            var pageable = Pageable.from(0, SIZE)
            var pagedDataSeries: Page<DataSeriesEntity>
            do {
                pagedDataSeries = dataSeriesRepository.findAll(pageable)
                handleQueryUpdate(pagedDataSeries)
                pageable = pagedDataSeries.nextPageable()
            } while (pagedDataSeries.pageNumber < pagedDataSeries.totalPages - 1)
        }
    }

    /**
     * Handle the update of each query for a given batch of data series entity.
     * Each data series is updated on its own, so that one failure does not keep the others with their former query.
     */
    private suspend fun handleQueryUpdate(pagedDataSeries: Page<DataSeriesEntity>) {
        val tenantIdReference = mutableMapOf<Long, String>()
        logger.trace { "Updating the queries of ${pagedDataSeries.numberOfElements} retrieved data series" }
        val countOfUpdatedQueries = pagedDataSeries.content.count { dataSeriesEntity ->
            try {
                val tenant = tenantIdReference.getOrPut(dataSeriesEntity.tenantId) {
                    tenantProvider.findReferenceById(dataSeriesEntity.tenantId)
                }
                dataSeriesEntity.query = createQueryOrNull(tenant, dataSeriesEntity)
                dataSeriesRepository.update(dataSeriesEntity)
                true
            } catch (ex: Exception) {
                logger.error(ex) { "Encountered an error while trying to update the data series ${dataSeriesEntity.reference}: ${ex.message}" }
                false
            }
        }
        logger.info { "Successfully updated $countOfUpdatedQueries queries of the data series" }
    }

    /**
     * Creates the query of the data series, or returns null when it cannot be created: a series stored with values
     * that are no longer accepted then returns no data rather than keeping a query generated by a former version.
     */
    private suspend fun createQueryOrNull(tenant: String, dataSeriesEntity: DataSeriesEntity): String? = try {
        dataProvider.createQuery(
            tenant, dataSeriesEntity.dataType, QueryDescription(
                filters = convertFilters(
                    tenant,
                    dataSeriesEntity.dataType,
                    dataSeriesEntity.valueName,
                    dataSeriesEntity.filters.map { it.toModel() }
                ),
                fieldName = dataSeriesEntity.fieldName,
                aggregationOperation = dataSeriesEntity.aggregationOperation ?: QueryAggregationOperator.COUNT,
                timeframeUnit = dataSeriesEntity.timeframeUnitAsDuration
            )
        ).takeUnless(String::isNullOrBlank)
    } catch (ex: Exception) {
        logger.warn(ex) { "The query of the data series ${dataSeriesEntity.reference} cannot be created and is removed: ${ex.message}" }
        null
    }

    companion object {
        val logger = logger()
        private const val SIZE = 10

        /**
         * Prefix of the clause names that apply to tags.
         */
        private const val TAG_PREFIX = "tag."

        /**
         * Prefixes the data providers accept to identify a clause on a tag.
         */
        private val TAG_PREFIXES = listOf(TAG_PREFIX, "tags.")
    }
}