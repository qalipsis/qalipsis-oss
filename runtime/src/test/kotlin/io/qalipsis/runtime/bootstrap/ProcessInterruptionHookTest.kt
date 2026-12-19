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

package io.qalipsis.runtime.bootstrap

import assertk.assertThat
import assertk.assertions.containsExactly
import io.micronaut.context.ApplicationContext
import io.mockk.coEvery
import io.mockk.coVerifyOrder
import io.mockk.confirmVerified
import io.mockk.every
import io.mockk.impl.annotations.RelaxedMockK
import io.mockk.verify
import io.qalipsis.core.lifetime.ProcessInterruptionHandler
import io.qalipsis.test.mockk.WithMockk
import io.qalipsis.test.mockk.relaxedMockk
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.Timeout
import java.time.Duration
import java.util.Optional

@WithMockk
internal class ProcessInterruptionHookTest {

    @RelaxedMockK
    private lateinit var applicationContext: ApplicationContext

    @RelaxedMockK
    private lateinit var runtime: Runtime

    private lateinit var hook: ProcessInterruptionHook

    @BeforeEach
    internal fun setUp() {
        every { applicationContext.isRunning } returns true
        every {
            applicationContext.getProperty(ProcessInterruptionHook.TIMEOUT_PROPERTY, Duration::class.java)
        } returns Optional.empty()
        hook = ProcessInterruptionHook(applicationContext, runtime)
    }

    @Test
    internal fun `given a registered hook when the execution completes without interruption then the hook is removed`() {
        // given
        hook.register()

        // when
        hook.complete(202)

        // then
        verify {
            runtime.addShutdownHook(any())
            runtime.removeShutdownHook(any())
        }
        confirmVerified(runtime)
    }

    @Test
    @Timeout(20)
    internal fun `given no interruption handler when the process is interrupted then the hook ends immediately`() {
        // given
        every { applicationContext.getBeansOfType(ProcessInterruptionHandler::class.java) } returns emptyList()

        // when
        hook.onInterruption()

        // then
        confirmVerified(runtime)
    }

    @Test
    @Timeout(20)
    internal fun `given handlers when the process is interrupted then they are interrupted in order and the process exits with the execution code`() {
        // given
        val interruptedHandlers = mutableListOf<String>()
        val lastHandler = handler(order = 2) {
            interruptedHandlers += "last"
            // Simulates the end of the execution, released by the interruption.
            hook.complete(202)
        }
        val firstHandler = handler(order = 1) { interruptedHandlers += "first" }
        every { applicationContext.getBeansOfType(ProcessInterruptionHandler::class.java) } returns
                listOf(lastHandler, firstHandler)

        // when
        hook.onInterruption()

        // then
        assertThat(interruptedHandlers).containsExactly("first", "last")
        coVerifyOrder {
            firstHandler.interrupt()
            lastHandler.interrupt()
        }
        verify { runtime.halt(202) }
        confirmVerified(runtime)
    }

    @Test
    @Timeout(20)
    internal fun `given a handler when the interrupted execution completes successfully then the process exits with the interruption status`() {
        // given
        val handler = handler(order = 0) { hook.complete(0) }
        every { applicationContext.getBeansOfType(ProcessInterruptionHandler::class.java) } returns listOf(handler)

        // when
        hook.onInterruption()

        // then
        confirmVerified(runtime)
    }

    @Test
    @Timeout(20)
    internal fun `given a handler when the interrupted execution does not complete in time then the hook ends without forcing the exit code`() {
        // given
        every {
            applicationContext.getProperty(ProcessInterruptionHook.TIMEOUT_PROPERTY, Duration::class.java)
        } returns Optional.of(Duration.ofMillis(100))
        val handler = handler(order = 0) {}
        every { applicationContext.getBeansOfType(ProcessInterruptionHandler::class.java) } returns listOf(handler)

        // when
        hook.onInterruption()

        // then
        confirmVerified(runtime)
    }

    @Test
    @Timeout(20)
    internal fun `given a failing handler when the process is interrupted then the next handlers are still interrupted`() {
        // given
        val failingHandler = handler(order = 1) { throw RuntimeException("Something wrong") }
        val handler = handler(order = 2) { hook.complete(202) }
        every { applicationContext.getBeansOfType(ProcessInterruptionHandler::class.java) } returns
                listOf(failingHandler, handler)

        // when
        hook.onInterruption()

        // then
        verify { runtime.halt(202) }
    }

    private fun handler(order: Int, onInterrupt: () -> Unit) = relaxedMockk<ProcessInterruptionHandler> {
        every { this@relaxedMockk.order } returns order
        coEvery { interrupt() } answers { onInterrupt() }
    }
}
