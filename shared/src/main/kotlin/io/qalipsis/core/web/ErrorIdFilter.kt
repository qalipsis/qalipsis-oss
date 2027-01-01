/*
 * QALIPSIS
 * Copyright (C) 2027 AERIS IT Solutions GmbH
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

package io.qalipsis.core.web

import io.micronaut.core.order.Ordered
import io.micronaut.http.MutableHttpResponse
import io.micronaut.http.annotation.ResponseFilter
import io.micronaut.http.annotation.ServerFilter
import io.micronaut.http.filter.ServerFilterPhase

/**
 * Adds the [error ID][ErrorIds] to the headers of the error responses, whatever produced them.
 *
 * The filter runs within the one of the tracing, so that the trace of the request is still the current one.
 *
 * @author Eric Jessé
 */
@ServerFilter(ServerFilter.MATCH_ALL_PATTERN)
class ErrorIdFilter : Ordered {

    @ResponseFilter
    fun addErrorId(response: MutableHttpResponse<*>) {
        if (response.code() >= MIN_ERROR_STATUS) {
            ErrorIds.current()?.let { response.header(ErrorIds.HEADER, it) }
        }
    }

    override fun getOrder() = ServerFilterPhase.TRACING.after()

    private companion object {

        const val MIN_ERROR_STATUS = 400
    }
}
