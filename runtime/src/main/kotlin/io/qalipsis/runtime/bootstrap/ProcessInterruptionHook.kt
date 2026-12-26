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

import io.micronaut.context.ApplicationContext
import io.qalipsis.api.lang.tryAndLogOrNull
import io.qalipsis.api.logging.LoggerHelper.logger
import io.qalipsis.core.lifetime.ProcessInterruptionHandler
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import java.time.Duration
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

/**
 * JVM shutdown hook that lets the active [ProcessInterruptionHandler]s properly end the pending operations when the
 * process is interrupted (Ctrl+C / SIGINT, SIGTERM...) during the execution.
 *
 * Since the JVM halts as soon as all its shutdown hooks are complete, the hook then waits, within the timeout
 * configured by [TIMEOUT_PROPERTY], until the regular execution reports its completion with [complete].
 * The process then exits with the exit code of the execution when it is not 0, or with the status of the interruption
 * otherwise.
 *
 * When no [ProcessInterruptionHandler] is active, the process exits immediately as usual.
 *
 * @author Eric Jessé
 */
internal class ProcessInterruptionHook(
    private val applicationContext: ApplicationContext,
    private val runtime: Runtime = Runtime.getRuntime()
) {

    private val hook = Thread(::onInterruption, "qalipsis-interruption")

    private val executionCompletion = CountDownLatch(1)

    private val interrupted = AtomicBoolean(false)

    @Volatile
    private var exitCode = 0

    fun register() {
        runtime.addShutdownHook(hook)
    }

    /**
     * Reports the end of the regular execution, once the application context is closed.
     */
    fun complete(exitCode: Int) {
        this.exitCode = exitCode
        executionCompletion.countDown()
        if (!interrupted.get()) {
            // Fails when the shutdown of the JVM is already in progress, then the hook stays registered.
            runCatching { runtime.removeShutdownHook(hook) }
        }
    }

    internal fun onInterruption() {
        interrupted.set(true)
        val handlers = interruptionHandlers()
        if (handlers.isNotEmpty() && executionCompletion.count > 0) {
            val timeout = applicationContext.getProperty(TIMEOUT_PROPERTY, Duration::class.java).orElse(DEFAULT_TIMEOUT)
            val deadline = System.nanoTime() + timeout.toNanos()
            log.warn { "The process was interrupted, waiting at most $timeout for the pending operations to complete" }
            runBlocking {
                withTimeoutOrNull(timeout.toMillis()) {
                    handlers.forEach { handler -> tryAndLogOrNull(log) { handler.interrupt() } }
                }
            }
            if (executionCompletion.await((deadline - System.nanoTime()).coerceAtLeast(0), TimeUnit.NANOSECONDS)) {
                exitWithExecutionCode()
            } else {
                log.error { "The pending operations could not complete within $timeout, the process exits" }
            }
        }
    }

    private fun interruptionHandlers() = runCatching {
        if (applicationContext.isRunning) {
            applicationContext.getBeansOfType(ProcessInterruptionHandler::class.java).sortedBy { it.order }
        } else {
            emptyList()
        }
    }.getOrDefault(emptyList())

    /**
     * Halts the JVM with the exit code of the execution, since the one provided to [System.exit] by the main thread
     * is ignored once the shutdown sequence is started.
     */
    private fun exitWithExecutionCode() {
        exitCode.takeIf { it != 0 }?.let { code ->
            System.out.flush()
            System.err.flush()
            runtime.halt(code)
        }
    }

    companion object {

        /**
         * Configuration property of the maximal duration to wait for the pending operations to complete,
         * after the process was interrupted.
         */
        const val TIMEOUT_PROPERTY = "runtime.interruption-timeout"

        val DEFAULT_TIMEOUT: Duration = Duration.ofSeconds(30)

        private val log = logger()
    }
}
