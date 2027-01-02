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

import io.opentelemetry.api.OpenTelemetry
import io.opentelemetry.api.trace.SpanKind
import io.opentelemetry.api.trace.StatusCode
import jakarta.inject.Singleton

/**
 * Starts the OpenTelemetry traces of the tasks executed in background, such as the scheduled ones, so that their logs
 * and the messages they send share an ID.
 *
 * @author Eric Jessé
 */
@Singleton
class TaskTracing(openTelemetry: OpenTelemetry) {

    private val tracer = openTelemetry.getTracer(INSTRUMENTATION_NAME)

    /**
     * Executes [block] in a span named [taskName] starting a new trace, whatever the current context.
     * The context remains current during [block] only: the coroutines launched from [block] have to propagate it,
     * see [io.opentelemetry.extension.kotlin.asContextElement].
     */
    fun <T> inNewTrace(taskName: String, block: () -> T): T {
        val span = tracer.spanBuilder(taskName).setNoParent().setSpanKind(SpanKind.INTERNAL).startSpan()
        return try {
            span.makeCurrent().use { block() }
        } catch (e: Exception) {
            span.recordException(e)
            span.setStatus(StatusCode.ERROR)
            throw e
        } finally {
            span.end()
        }
    }

    private companion object {

        const val INSTRUMENTATION_NAME = "io.qalipsis.tasks"
    }
}
