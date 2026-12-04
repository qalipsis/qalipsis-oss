/*
 * QALIPSIS
 * Copyright (C) 2026 AERIS IT Solutions GmbH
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

import java.time.Duration
import java.time.Instant

/**
 * Result of a time-series query, with the time window actually applied to it.
 *
 * @property data the result of the query
 * @property appliedWindow the window and timeframe actually used to execute the query after their adjustment to the campaigns
 * and the storage limits, null when no query was executed
 */
data class TimeSeriesQueryResult<out T>(
    val data: T,
    val appliedWindow: AppliedTimeWindow? = null
)

/**
 * Time window and size of the time-buckets actually used to execute a time-series query.
 *
 * @property from start of the window, never before the start of the earliest campaign
 * @property until end of the window, never after the end of the latest campaign
 * @property timeframe size of the time-buckets, never less than the minimum allowed for the duration of the campaigns
 */
data class AppliedTimeWindow(
    val from: Instant,
    val until: Instant,
    val timeframe: Duration
)
