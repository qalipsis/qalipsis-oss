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

package io.qalipsis.runtime.logging

import ch.qos.logback.classic.Level
import ch.qos.logback.classic.Logger
import ch.qos.logback.classic.LoggerContext
import ch.qos.logback.classic.spi.LoggingEvent
import ch.qos.logback.classic.turbo.TurboFilter
import ch.qos.logback.core.spi.FilterReply
import io.qalipsis.core.redaction.SecretRedactor
import io.qalipsis.runtime.Configurer
import jakarta.inject.Singleton
import org.slf4j.LoggerFactory
import org.slf4j.Marker
import org.slf4j.helpers.MessageFormatter

/**
 * Masks the values of the known secrets in the logs.
 */
@Singleton
internal class SecretRedactionConfigurer : Configurer {

    override fun configure() {
        val loggerContext = LoggerFactory.getILoggerFactory() as LoggerContext
        if (loggerContext.turboFilterList.none { it is SecretRedactionFilter }) {
            loggerContext.addTurboFilter(SecretRedactionFilter().apply { start() })
        }
    }
}

/**
 * Replaces the log events containing a secret by a copy with the secret masked. Acting before the appenders are called
 * makes it independent of their configuration: pattern, JSON, file...
 */
internal class SecretRedactionFilter : TurboFilter() {

    override fun decide(
        marker: Marker?, logger: Logger, level: Level, format: String?, params: Array<out Any?>?, t: Throwable?
    ): FilterReply {
        // There is no format when a logger is only asked whether its level is enabled.
        if (!SecretRedactor.isActive || format == null || !level.isGreaterOrEqual(logger.effectiveLevel)) {
            return FilterReply.NEUTRAL
        }
        val formatted = MessageFormatter.arrayFormat(format, params)
        val message = formatted.message.orEmpty()
        // The exception is either explicit, or the last parameter.
        val throwable = t ?: formatted.throwable
        val redactedMessage = SecretRedactor.redact(message)
        val redactedThrowable = throwable?.let(SecretRedactor::redact)
        return if (redactedMessage == message && redactedThrowable === throwable) {
            FilterReply.NEUTRAL
        } else {
            val event = LoggingEvent(Logger.FQCN, logger, level, redactedMessage, redactedThrowable, null)
            marker?.let(event::addMarker)
            logger.callAppenders(event)
            FilterReply.DENY
        }
    }
}
