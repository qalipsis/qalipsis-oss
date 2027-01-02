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

package io.qalipsis.core.tracing

import assertk.assertThat
import assertk.assertions.isEqualTo
import assertk.assertions.isFalse
import assertk.assertions.isNotEqualTo
import assertk.assertions.isTrue
import io.opentelemetry.api.trace.Span
import io.opentelemetry.api.trace.SpanContext
import io.opentelemetry.api.trace.TraceFlags
import io.opentelemetry.api.trace.TraceState
import io.opentelemetry.sdk.OpenTelemetrySdk
import io.opentelemetry.sdk.trace.SdkTracerProvider
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows

internal class TaskTracingTest {

    private val taskTracing =
        TaskTracing(OpenTelemetrySdk.builder().setTracerProvider(SdkTracerProvider.builder().build()).build())

    @Test
    fun `should execute the task in a new trace when a trace is current`() {
        // given
        val currentSpan = Span.wrap(
            SpanContext.create(TRACE_ID, "00f067aa0ba902b7", TraceFlags.getSampled(), TraceState.getDefault())
        )

        // when
        val taskSpanContext = currentSpan.makeCurrent().use {
            taskTracing.inNewTrace("my-task") { Span.current().spanContext }
        }

        // then
        assertThat(taskSpanContext.isValid).isTrue()
        assertThat(taskSpanContext.traceId).isNotEqualTo(TRACE_ID)
        assertThat(Span.current().spanContext.isValid).isFalse()
    }

    @Test
    fun `should return the result of the task and rethrow its exceptions`() {
        assertThat(taskTracing.inNewTrace("my-task") { 12 }).isEqualTo(12)
        assertThrows<IllegalStateException> { taskTracing.inNewTrace("my-task") { error("Failure") } }
        assertThat(Span.current().spanContext.isValid).isFalse()
    }

    private companion object {

        const val TRACE_ID = "4bf92f3577b34da6a3ce929d0e0e4736"
    }
}
