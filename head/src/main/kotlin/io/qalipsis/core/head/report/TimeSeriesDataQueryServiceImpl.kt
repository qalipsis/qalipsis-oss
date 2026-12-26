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
import io.micronaut.context.annotation.Requires
import io.qalipsis.api.logging.LoggerHelper.logger
import io.qalipsis.api.query.AggregationQueryExecutionContext
import io.qalipsis.api.query.DataRetrievalQueryExecutionContext
import io.qalipsis.api.query.Page
import io.qalipsis.api.report.TimeSeriesDataProvider
import io.qalipsis.api.report.TimeSeriesRecord
import io.qalipsis.api.report.TimeSeriesValues
import io.qalipsis.core.annotations.LogInput
import io.qalipsis.core.head.jdbc.entity.DataSeriesEntity
import io.qalipsis.core.head.jdbc.entity.Defaults
import io.qalipsis.core.head.jdbc.repository.CampaignRepository
import io.qalipsis.core.head.jdbc.repository.CampaignsInstantsAndDuration
import io.qalipsis.core.head.jdbc.repository.DataSeriesRepository
import io.qalipsis.core.head.security.UserProvider
import jakarta.inject.Singleton
import java.time.Duration

/**
 * Implementation of [TimeSeriesDataQueryService] used when no bean of [TimeSeriesDataProvider] can be found.
 *
 * @author Eric Jessé
 */
@Singleton
@Requires(beans = [TimeSeriesDataProvider::class])
class TimeSeriesDataQueryServiceImpl(
    private val timeSeriesDataProvider: TimeSeriesDataProvider,
    private val dataSeriesRepository: DataSeriesRepository,
    private val campaignRepository: CampaignRepository,
    private val userProvider: UserProvider,
) : TimeSeriesDataQueryService {

    @LogInput
    override suspend fun render(
        tenant: String,
        dataSeriesReferences: Set<String>,
        queryExecutionRequest: AggregationQueryExecutionRequest,
        username: String?
    ): TimeSeriesQueryResult<Map<String, TimeSeriesValues>> {
        val dataSeries = findDataSeries(tenant, dataSeriesReferences, username).filterNot { it.query.isNullOrBlank() }
        return if (dataSeries.isNotEmpty()) {
            campaignRepository.findInstantsAndDuration(tenant, queryExecutionRequest.campaignsReferences)
                ?.takeIf { it.hasValues }
                ?.let { campaignsInstantsAndDuration ->
                    val actualContext = sanitizeAggregationRequest(queryExecutionRequest, campaignsInstantsAndDuration)
                    log.debug { "Actual normalized query context: $actualContext" }

                    TimeSeriesQueryResult(
                        data = timeSeriesDataProvider.executeAggregations(
                            dataSeries.associate { it.reference to it.query!! },
                            actualContext
                        ),
                        appliedWindow = AppliedTimeWindow(
                            actualContext.from,
                            actualContext.until,
                            actualContext.aggregationTimeframe
                        )
                    )
                } ?: TimeSeriesQueryResult(emptyMap())
        } else {
            log.info { "No data series with prepared queries could be found in tenant $tenant with the specified references $dataSeriesReferences" }
            TimeSeriesQueryResult(emptyMap())
        }
    }

    /**
     * Fetches the data series, restricted to the ones readable by [username] when specified.
     */
    private suspend fun findDataSeries(tenant: String, references: Set<String>, username: String?): List<DataSeriesEntity> {
        val actualReferences = if (username == null || references.isEmpty()) {
            references
        } else {
            userProvider.findIdByUsername(username)?.let { userId ->
                dataSeriesRepository.findReadableReferences(tenant, listOf(tenant, Defaults.TENANT), userId, references)
            }.orEmpty()
        }
        return if (actualReferences.isEmpty()) {
            emptyList()
        } else {
            dataSeriesRepository.findAllByTenantAndReferences(tenant, actualReferences)
        }
    }

    /**
     * Sanitizes the aggregation context, to ensure that the properties are not overreaching the allowed values.
     *
     * @param queryExecutionRequest original execution context to sanitize
     * @param campaignsInstantsAndDuration bound instants and durations of the campaigns to aggregate the data on
     */
    @KTestable
    private fun sanitizeAggregationRequest(
        queryExecutionRequest: AggregationQueryExecutionRequest,
        campaignsInstantsAndDuration: CampaignsInstantsAndDuration
    ): AggregationQueryExecutionContext {
        val minAggregationTimeframe =
            calculateMinimumAggregationTimeframe(campaignsInstantsAndDuration.maxDuration!!)
        return AggregationQueryExecutionContext(
            tenant = queryExecutionRequest.tenant,
            campaignsReferences = queryExecutionRequest.campaignsReferences,
            scenariosNames = queryExecutionRequest.scenariosNames,
            zones = queryExecutionRequest.zones,
            from = queryExecutionRequest.from?.coerceAtLeast(campaignsInstantsAndDuration.minStart!!)
                ?: campaignsInstantsAndDuration.minStart!!,
            until = queryExecutionRequest.until?.coerceAtMost(campaignsInstantsAndDuration.maxEnd!!)
                ?: campaignsInstantsAndDuration.maxEnd!!,
            aggregationTimeframe = queryExecutionRequest.aggregationTimeframe
                ?.coerceAtLeast(minAggregationTimeframe) ?: minAggregationTimeframe,
        )
    }

    @LogInput
    override suspend fun search(
        tenant: String,
        dataSeriesReferences: Set<String>,
        queryExecutionRequest: DataRetrievalQueryExecutionRequest,
        username: String?
    ): TimeSeriesQueryResult<Map<String, Page<out TimeSeriesRecord>>> {
        val dataSeries = findDataSeries(tenant, dataSeriesReferences, username).filter { it.query != null }
        return if (dataSeries.isNotEmpty()) {
            campaignRepository.findInstantsAndDuration(tenant, queryExecutionRequest.campaignsReferences)
                ?.takeIf { it.hasValues }
                ?.let { campaignsInstantsAndDuration ->
                    val actualContext = sanitizeRetrievalRequest(queryExecutionRequest, campaignsInstantsAndDuration)
                    log.debug { "Actual normalized query context: $actualContext" }

                    TimeSeriesQueryResult(
                        data = timeSeriesDataProvider.retrieveRecords(
                            dataSeries.associate { it.reference to it.query!! },
                            actualContext
                        ),
                        appliedWindow = AppliedTimeWindow(
                            actualContext.from,
                            actualContext.until,
                            actualContext.aggregationTimeframe
                        )
                    )
                } ?: TimeSeriesQueryResult(emptyMap())
        } else {
            log.info { "No data series with prepared queries could be found in tenant $tenant with the specified references $dataSeriesReferences" }
            TimeSeriesQueryResult(emptyMap())
        }
    }

    /**
     * Sanitizes the retrieval context, to ensure that the properties are not overreaching the allowed values.
     *
     * @param queryExecutionRequest original execution context to sanitize
     * @param campaignsInstantsAndDuration bound instants and durations of the campaigns to retrieve the data on
     */
    @KTestable
    private fun sanitizeRetrievalRequest(
        queryExecutionRequest: DataRetrievalQueryExecutionRequest,
        campaignsInstantsAndDuration: CampaignsInstantsAndDuration
    ): DataRetrievalQueryExecutionContext {
        val minAggregationTimeframe =
            calculateMinimumAggregationTimeframe(campaignsInstantsAndDuration.maxDuration!!)
        return DataRetrievalQueryExecutionContext(
            tenant = queryExecutionRequest.tenant,
            campaignsReferences = queryExecutionRequest.campaignsReferences,
            scenariosNames = queryExecutionRequest.scenariosNames,
            zones = queryExecutionRequest.zones,
            from = queryExecutionRequest.from.coerceAtLeast(campaignsInstantsAndDuration.minStart!!),
            until = queryExecutionRequest.until.coerceAtMost(campaignsInstantsAndDuration.maxEnd!!),
            aggregationTimeframe = queryExecutionRequest.aggregationTimeframe
                ?.coerceAtLeast(minAggregationTimeframe) ?: minAggregationTimeframe,
            page = queryExecutionRequest.page,
            size = queryExecutionRequest.size,
            sort = queryExecutionRequest.sort?.uppercase()?.also {
                require(it in SORT_DIRECTIONS) { "The sort direction should be one of $SORT_DIRECTIONS but was $it" }
            }
        )
    }

    /**
     * Calculates the minimum allowed size of time-buckets for the aggregations.
     *
     * @param campaignMaxDuration the maximum known duration of campaigns to request
     *
     */
    @KTestable
    private fun calculateMinimumAggregationTimeframe(campaignMaxDuration: Duration): Duration {
        val referenceTimeframe = campaignMaxDuration.dividedBy(AGGREGATION_MAX_BUCKETS)
        var minTimeframe: Duration = Duration.ZERO
        val aggregationStagesIterator = AGGREGATION_STAGES.iterator()

        while (aggregationStagesIterator.hasNext() && minTimeframe < referenceTimeframe) {
            minTimeframe = aggregationStagesIterator.next()
        }
        return minTimeframe
    }

    private companion object {

        val log = logger()

        /**
         * Maximal number of buckets/points to use as aggregations ranges.
         */
        const val AGGREGATION_MAX_BUCKETS = 400L

        /**
         * Directions of the sorting by time supported by the [TimeSeriesDataProvider]s. The value is passed as is
         * to the provider, which might add it to the statement verbatim: any other value must be refused.
         */
        val SORT_DIRECTIONS = setOf("ASC", "DESC")

        /**
         * Stages to force the aggregation when the user-specified timeframe is too small.
         */
        val AGGREGATION_STAGES =
            listOf(
                Duration.ofSeconds(1),
                Duration.ofSeconds(5),
                Duration.ofSeconds(10),
                Duration.ofSeconds(30),
                Duration.ofMinutes(1),
                Duration.ofMinutes(5),
                Duration.ofMinutes(10),
                Duration.ofMinutes(30),
                Duration.ofHours(1),
                Duration.ofHours(2),
                Duration.ofHours(4),
                Duration.ofHours(6),
                Duration.ofHours(12),
                Duration.ofDays(1),
                Duration.ofDays(2),
                Duration.ofDays(7),
            )

    }
}