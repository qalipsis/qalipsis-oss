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

package io.qalipsis.runtime.logging

import assertk.all
import assertk.assertThat
import assertk.assertions.doesNotContainKey
import assertk.assertions.hasSize
import assertk.assertions.isEqualTo
import assertk.assertions.isInstanceOf
import assertk.assertions.key
import assertk.assertions.single
import ch.qos.logback.classic.Level
import ch.qos.logback.classic.LoggerContext
import ch.qos.logback.classic.spi.ILoggingEvent
import ch.qos.logback.core.read.ListAppender
import io.micronaut.context.env.Environment
import io.mockk.mockk
import io.opentelemetry.api.trace.Span
import io.opentelemetry.api.trace.SpanContext
import io.opentelemetry.api.trace.TraceFlags
import io.opentelemetry.api.trace.TraceState
import io.opentelemetry.instrumentation.logback.mdc.v1_0.OpenTelemetryAppender
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.slf4j.LoggerFactory

internal class LogbackConfigurerTest {

    private val loggerContext = LoggerFactory.getILoggerFactory() as LoggerContext

    private val logger = loggerContext.getLogger("trace-test")

    private val eventsLogger = loggerContext.getLogger("events")

    private val appender = ListAppender<ILoggingEvent>()

    private val eventsAppender = ListAppender<ILoggingEvent>()

    @BeforeEach
    internal fun setUp() {
        listOf(logger to appender, eventsLogger to eventsAppender).forEach { (logger, appender) ->
            appender.start()
            logger.addAppender(appender)
            logger.level = Level.INFO
            logger.isAdditive = false
        }
    }

    @AfterEach
    internal fun tearDown() {
        logger.detachAndStopAllAppenders()
        eventsLogger.detachAndStopAllAppenders()
    }

    @Test
    fun `should add the trace and span IDs to the MDC of the logs but the events`() {
        // given
        val configuration = LoggingConfiguration(mockk<Environment>(relaxed = true)).apply {
            loggingLevels = emptyMap()
        }
        // Even called several times, the appenders are only wrapped once.
        repeat(2) { LogbackConfigurer(configuration, false, false).configure() }

        // when
        Span.wrap(SpanContext.create(TRACE_ID, SPAN_ID, TraceFlags.getSampled(), TraceState.getDefault()))
            .makeCurrent().use {
                logger.info("A log")
                eventsLogger.info("An event")
            }

        // then
        assertThat(logger.iteratorForAppenders().asSequence().toList()).single()
            .isInstanceOf(OpenTelemetryAppender::class)
        assertThat(appender.list).single().transform { it.mdcPropertyMap }.all {
            key(LogbackConfigurer.TRACE_ID_KEY).isEqualTo(TRACE_ID)
            key(LogbackConfigurer.SPAN_ID_KEY).isEqualTo(SPAN_ID)
        }
        assertThat(eventsAppender.list).hasSize(1)
        assertThat(eventsAppender.list.single().mdcPropertyMap).doesNotContainKey(LogbackConfigurer.TRACE_ID_KEY)
    }

    private companion object {

        const val TRACE_ID = "4bf92f3577b34da6a3ce929d0e0e4736"

        const val SPAN_ID = "00f067aa0ba902b7"
    }
}
