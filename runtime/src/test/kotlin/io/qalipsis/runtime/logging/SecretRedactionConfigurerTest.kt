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

import assertk.all
import assertk.assertThat
import assertk.assertions.containsExactly
import assertk.assertions.hasSize
import assertk.assertions.isEmpty
import assertk.assertions.isEqualTo
import assertk.assertions.isNotNull
import ch.qos.logback.classic.Level
import ch.qos.logback.classic.Logger
import ch.qos.logback.classic.LoggerContext
import ch.qos.logback.classic.spi.ILoggingEvent
import ch.qos.logback.core.read.ListAppender
import io.qalipsis.core.redaction.SecretRedactor
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.slf4j.LoggerFactory

internal class SecretRedactionConfigurerTest {

    private val loggerContext = LoggerFactory.getILoggerFactory() as LoggerContext

    private val logger: Logger = loggerContext.getLogger("redaction-test")

    private val appender = ListAppender<ILoggingEvent>()

    @BeforeEach
    internal fun setUp() {
        appender.list.clear()
        appender.start()
        logger.addAppender(appender)
        logger.level = Level.INFO
        logger.isAdditive = false
        // Even called several times, only one filter is added.
        repeat(2) { SecretRedactionConfigurer().configure() }
        SecretRedactor.register("s3cr3t")
    }

    @AfterEach
    internal fun tearDown() {
        SecretRedactor.clear()
        logger.detachAppender(appender)
        loggerContext.turboFilterList.removeIf { it is SecretRedactionFilter }
    }

    @Test
    internal fun `given a secret in the message, the parameters or the exception when logging then it is masked`() {
        logger.info("Password s3cr3t")
        logger.info("Password {} of {}", "s3cr3t", "me")
        logger.error("Failure", IllegalStateException("Password s3cr3t"))

        assertThat(appender.list).all {
            transform { events -> events.map { it.formattedMessage } }
                .containsExactly("Password ******", "Password ****** of me", "Failure")
            transform { it.last().throwableProxy.message }.isEqualTo("java.lang.IllegalStateException: Password ******")
            transform { it.last().level }.isEqualTo(Level.ERROR)
        }
        assertThat(loggerContext.turboFilterList.filterIsInstance<SecretRedactionFilter>()).hasSize(1)
    }

    @Test
    internal fun `given no secret in the event when logging then it is not changed`() {
        val exception = IllegalStateException("Failure")
        logger.info("Hello {}", "me", exception)

        assertThat(appender.list.single()).all {
            transform { it.message }.isEqualTo("Hello {}")
            transform { it.formattedMessage }.isEqualTo("Hello me")
            transform { it.throwableProxy }.isNotNull().transform { it.className }.isEqualTo("java.lang.IllegalStateException")
        }
    }

    @Test
    internal fun `given a secret and a disabled level when logging then nothing is logged`() {
        logger.debug("Password s3cr3t")

        assertThat(appender.list).isEmpty()
    }
}
