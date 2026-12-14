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

package io.qalipsis.core.scenario.descriptor.expression

import io.micronaut.core.annotation.Introspected
import java.time.Duration
import java.time.Instant

/**
 * Same shapes as the results of the netty HTTP steps.
 */
@Introspected
interface HttpResponse<B> {
    val status: HttpStatus
    val headers: Map<String, String>
    val body: B?
    val bodyBytes: ByteArray?
}

@Introspected
data class HttpStatus(val code: Int, val reason: String)

internal class DefaultHttpResponse<B>(
    override val status: HttpStatus,
    override val headers: Map<String, String>,
    override val body: B?,
    override val bodyBytes: ByteArray? = null
) : HttpResponse<B>

@Introspected
class HttpResult<I, O>(val input: I, val response: HttpResponse<O>?, val timeToLastByte: Duration?)

@Introspected
data class Order(
    val id: Long,
    val customer: String,
    val sku: String,
    val quantity: Int,
    val price: Double,
    val currency: String,
    val paid: Boolean,
    val createdAt: Instant,
    val tags: List<String>,
    val comment: String?
)

class NotIntrospected(val value: Int)

object Samples {

    val order = Order(
        42, "ACME", "SKU-1", 3, 12.5, "EUR", true, Instant.parse("2026-12-14T10:00:00Z"), listOf("a", "b"), null
    )

    val httpResult = HttpResult(
        order,
        DefaultHttpResponse(HttpStatus(200, "OK"), mapOf("content-type" to "application/json"), order, "abc".toByteArray()),
        Duration.ofMillis(120)
    )
}
