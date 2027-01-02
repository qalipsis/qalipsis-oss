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

package io.qalipsis.core.head.web.handler

import assertk.all
import assertk.assertThat
import assertk.assertions.isEqualTo
import assertk.assertions.isNotNull
import assertk.assertions.key
import assertk.assertions.prop
import io.micronaut.context.annotation.Property
import io.micronaut.core.type.Argument
import io.micronaut.context.annotation.PropertySource
import io.micronaut.http.HttpRequest
import io.micronaut.http.HttpStatus
import io.micronaut.http.client.HttpClient
import io.micronaut.http.client.annotation.Client
import io.micronaut.http.client.exceptions.HttpClientResponseException
import io.micronaut.test.extensions.junit5.annotation.MicronautTest
import io.qalipsis.core.configuration.ExecutionEnvironments
import io.qalipsis.core.web.ErrorIds
import jakarta.inject.Inject
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows

/**
 * Verifies that the error responses contain the ID of the trace of the request.
 *
 * @author Eric Jessé
 */
@MicronautTest(environments = [ExecutionEnvironments.HEAD, ExecutionEnvironments.TRANSIENT, ExecutionEnvironments.SINGLE_HEAD])
@PropertySource(
    Property(name = "otel.traces.exporter", value = "none"),
    Property(name = "otel.metrics.exporter", value = "none"),
    Property(name = "otel.logs.exporter", value = "none"),
)
internal class ErrorIdIntegrationTest {

    @Inject
    @field:Client("/")
    private lateinit var httpClient: HttpClient

    @Test
    fun `should return the trace ID as error ID when an exception is handled by QALIPSIS`() {
        val exception = assertThrows<HttpClientResponseException> {
            httpClient.toBlocking().exchange(tracedRequest("/error-id/illegal-argument"), Map::class.java)
        }

        assertThat(exception.response).all {
            transform("status") { it.status() }.isEqualTo(HttpStatus.BAD_REQUEST)
            transform("header") { it.header(ErrorIds.HEADER) }.isEqualTo(TRACE_ID)
            transform("body") { it.getBody(BODY_TYPE).orElse(null) }.isNotNull().all {
                key("errorId").isEqualTo(TRACE_ID)
                key("errors").isEqualTo(listOf("The argument is illegal"))
            }
        }
    }

    @Test
    fun `should return the trace ID as error ID when the error is produced by Micronaut`() {
        val exception = assertThrows<HttpClientResponseException> {
            httpClient.toBlocking().exchange(
                HttpRequest.DELETE<Unit>("/error-id/illegal-argument").header(TRACE_PARENT_HEADER, TRACE_PARENT),
                Map::class.java
            )
        }

        assertThat(exception.response).all {
            transform("status") { it.status().code >= 400 }.isEqualTo(true)
            transform("header") { it.header(ErrorIds.HEADER) }.isEqualTo(TRACE_ID)
            transform("body") { it.getBody(BODY_TYPE).orElse(null) }.isNotNull().all {
                key("errorId").isEqualTo(TRACE_ID)
                transform("message") { it["message"] }.isNotNull()
            }
        }
    }

    @Test
    fun `should start a new trace when the request has none`() {
        val exception = assertThrows<HttpClientResponseException> {
            httpClient.toBlocking().exchange(HttpRequest.GET<Unit>("/error-id/required-value"), Map::class.java)
        }

        assertThat(exception.response).all {
            transform("status") { it.status() }.isEqualTo(HttpStatus.BAD_REQUEST)
            transform("header") { it.header(ErrorIds.HEADER) }.isNotNull().all {
                prop(String::length).isEqualTo(TRACE_ID.length)
                transform("body error ID") { id ->
                    exception.response.getBody(BODY_TYPE).orElse(null)?.get("errorId")
                }.isEqualTo(exception.response.header(ErrorIds.HEADER))
            }
        }
    }

    private fun tracedRequest(uri: String) =
        HttpRequest.GET<Unit>(uri).header(TRACE_PARENT_HEADER, TRACE_PARENT)

    private companion object {

        const val TRACE_ID = "4bf92f3577b34da6a3ce929d0e0e4736"

        const val TRACE_PARENT_HEADER = "traceparent"

        const val TRACE_PARENT = "00-$TRACE_ID-00f067aa0ba902b7-01"

        val BODY_TYPE: Argument<Map<String, Any>> = Argument.mapOf(String::class.java, Any::class.java)
    }
}
