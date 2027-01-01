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

import io.micronaut.context.annotation.Replaces
import io.micronaut.context.annotation.Requires
import io.micronaut.http.HttpResponse
import io.micronaut.http.server.exceptions.response.ErrorContext
import io.micronaut.http.server.exceptions.response.JsonErrorResponseBodyProvider
import jakarta.inject.Singleton

/**
 * Body of the JSON errors produced by Micronaut (unknown routes, rejected authentication...), which contains the
 * [error ID][ErrorIds] beside the message.
 *
 * @author Eric Jessé
 */
@Singleton
@Requires(classes = [JsonErrorResponseBodyProvider::class])
@Replaces(JsonErrorResponseBodyProvider::class)
class TracedJsonErrorResponseBodyProvider : JsonErrorResponseBodyProvider<TracedJsonError> {

    override fun body(errorContext: ErrorContext, response: HttpResponse<*>) = TracedJsonError(
        message = errorContext.errors.firstOrNull()?.message ?: response.reason(),
        errors = errorContext.errors.map { TracedJsonError.Detail(it.message, it.path.orElse(null)) },
        errorId = ErrorIds.current()
    )
}

/**
 * JSON error returned by [TracedJsonErrorResponseBodyProvider].
 */
data class TracedJsonError(
    val message: String,
    val errors: List<Detail>,
    val errorId: String?
) {

    data class Detail(
        val message: String,
        val path: String?
    )
}
