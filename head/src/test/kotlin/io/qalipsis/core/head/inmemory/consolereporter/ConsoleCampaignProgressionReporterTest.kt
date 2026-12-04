/*
 * QALIPSIS
 * Copyright (C) 2023 AERIS IT Solutions GmbH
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

package io.qalipsis.core.head.inmemory.consolereporter

import assertk.assertThat
import assertk.assertions.contains
import assertk.assertions.containsExactly
import assertk.assertions.isEqualTo
import assertk.assertions.isLessThanOrEqualTo
import assertk.assertions.isNotNull
import assertk.assertions.isNull
import assertk.assertions.isTrue
import ch.qos.logback.classic.spi.ILoggingEvent
import ch.qos.logback.core.ConsoleAppender
import com.varabyte.kotter.foundation.session
import com.varabyte.kotter.runtime.terminal.TerminalSize
import com.varabyte.kotter.runtime.terminal.inmemory.InMemoryTerminal
import io.micronaut.core.order.OrderUtil
import io.mockk.every
import io.mockk.mockk
import io.mockk.spyk
import io.qalipsis.core.campaigns.RunningCampaign
import io.qalipsis.core.head.hook.CampaignHook
import io.qalipsis.core.head.hook.ValidationCampaignHook
import io.qalipsis.core.head.inmemory.consolereporter.catadioptre.consoleAppender
import io.qalipsis.core.head.inmemory.consolereporter.catadioptre.renderingCompletion
import io.qalipsis.test.mockk.relaxedMockk
import kotlinx.coroutines.runBlocking
import io.qalipsis.core.head.inmemory.consolereporter.ConsoleCampaignProgressionReporter.Companion.WIDTH
import io.qalipsis.core.head.inmemory.consolereporter.ConsoleCampaignProgressionReporter.Companion.renderWidth
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.Timeout
import java.util.concurrent.TimeUnit

internal class ConsoleCampaignProgressionReporterTest {

    @Test
    fun `given other campaign hooks when ordering them then the console reporter is the last one`() {
        val reporter = ConsoleCampaignProgressionReporter(mockk())
        val validationHook = ValidationCampaignHook(mockk(), mockk())

        val hooks = listOf<CampaignHook>(reporter, validationHook).sortedWith(OrderUtil.COMPARATOR)

        assertThat(hooks).containsExactly(validationHook, reporter)
    }

    @Test
    fun `given a terminal with a known width when computing the render width then it is at least the default width`() {
        assertThat(renderWidth(80)).isEqualTo(WIDTH)
        assertThat(renderWidth(200)).isEqualTo(200)
    }

    @Test
    fun `given a terminal without TTY when rendering the report then the lines are limited to the default width`() {
        val terminal = InMemoryTerminal()
        assertThat(terminal.width).isEqualTo(TerminalSize.Unbounded.width)
        val campaignState = CampaignState("my-campaign").apply {
            scenarios["my-scenario"] = ScenarioState("my-scenario").apply {
                steps["my-step"] = StepState("my-step")
            }
        }
        val renderer = ConsoleRenderer(campaignState, mockk(relaxed = true))

        session(terminal = terminal) {
            section { renderer.render(this, renderWidth(width)) }.run()
        }

        val output = terminal.buffer.toString().replace(ANSI_ESCAPE, "")
        assertThat(output).contains("Scenario: my-scenario")
        assertThat(output.lines().maxOf { it.length }).isLessThanOrEqualTo(WIDTH)
    }

    @Test
    @Timeout(60, unit = TimeUnit.SECONDS)
    fun `given a live progression displayed when the campaign stops then the console logging is restored once the rendering is over`() =
        runBlocking {
            // given
            lateinit var reporter: ConsoleCampaignProgressionReporter
            val consoleAppender = RecordingConsoleAppender { reporter.renderingCompletion()?.isDone }
            reporter = liveReporter(consoleAppender)
            reporter.preCreate(relaxedMockk(), runningCampaign())

            // when
            reporter.afterStop("my-campaign")

            // then
            assertThat(consoleAppender.restorations).isEqualTo(1)
            assertThat(consoleAppender.renderingOverWhenRestored).isNotNull().isTrue()
            assertThat(reporter.consoleAppender().get()).isNull()
        }

    @Test
    @Timeout(60, unit = TimeUnit.SECONDS)
    fun `given a live progression displayed when the process is cancelled then the console logging is restored`() =
        runBlocking {
            // given
            val consoleAppender = RecordingConsoleAppender()
            val reporter = liveReporter(consoleAppender)
            reporter.preCreate(relaxedMockk(), runningCampaign())

            // when
            reporter.cancel()
            reporter.afterStop("my-campaign")

            // then
            assertThat(consoleAppender.restorations).isEqualTo(1)
            assertThat(reporter.consoleAppender().get()).isNull()
        }

    @Test
    fun `given no live progression displayed when the campaign stops then nothing fails`() = runBlocking {
        // given
        val reporter = ConsoleCampaignProgressionReporter(relaxedMockk())

        // when
        reporter.afterStop("my-campaign")
        reporter.cancel()

        // then
        assertThat(reporter.consoleAppender().get()).isNull()
    }

    /**
     * Creates a reporter rendering into an in-memory terminal and replacing the logback console appender by
     * [consoleAppender].
     */
    private fun liveReporter(consoleAppender: ConsoleAppender<*>) =
        spyk(ConsoleCampaignProgressionReporter(relaxedMockk()), recordPrivateCalls = true).also {
            every { it["defaultTerminal"]() } returns InMemoryTerminal()
            every { it["disableLogbackConsoleAppender"]() } returns consoleAppender
        }

    private fun runningCampaign() = relaxedMockk<RunningCampaign> {
        every { key } returns "my-campaign"
        every { scenarios } returns emptyMap()
    }

    /**
     * Console appender recording its restorations, and whether the live rendering was over at that time.
     */
    private class RecordingConsoleAppender(
        private val renderingOver: () -> Boolean? = { null }
    ) : ConsoleAppender<ILoggingEvent>() {

        var restorations = 0

        var renderingOverWhenRestored: Boolean? = null

        override fun start() {
            restorations++
            renderingOverWhenRestored = renderingOver()
        }
    }

    private companion object {

        val ANSI_ESCAPE = Regex("\u001B\\[[0-9;?]*[A-Za-z]")
    }
}
