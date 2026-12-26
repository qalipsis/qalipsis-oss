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
import io.qalipsis.api.query.Page
import io.qalipsis.api.report.TimeSeriesDataProvider
import io.qalipsis.api.report.TimeSeriesRecord
import io.qalipsis.api.report.TimeSeriesValues
import jakarta.inject.Singleton

/**
 * Implementation of [TimeSeriesDataQueryService] used when no bean of [TimeSeriesDataProvider] can be found.
 *
 * @author Eric Jessé
 */
@Singleton
@Requires(missingBeans = [TimeSeriesDataProvider::class])
class NoOpTimeSeriesDataQueryServiceImpl : TimeSeriesDataQueryService {

    override suspend fun render(
        tenant: String,
        dataSeriesReferences: Set<String>,
        queryExecutionRequest: AggregationQueryExecutionRequest,
        username: String?
    ): TimeSeriesQueryResult<Map<String, TimeSeriesValues>> = TimeSeriesQueryResult(emptyMap())

    override suspend fun search(
        tenant: String,
        dataSeriesReferences: Set<String>,
        queryExecutionContext: DataRetrievalQueryExecutionRequest,
        username: String?
    ): TimeSeriesQueryResult<Map<String, Page<out TimeSeriesRecord>>> = TimeSeriesQueryResult(emptyMap())
}