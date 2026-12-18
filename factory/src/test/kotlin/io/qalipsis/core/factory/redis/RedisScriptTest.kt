/*
 * QALIPSIS
 * Copyright (C) 2026 AERIS IT Solutions GmbH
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

package io.qalipsis.core.factory.redis

import assertk.assertThat
import assertk.assertions.containsOnly
import assertk.assertions.hasSize
import assertk.assertions.isEqualTo
import io.lettuce.core.ExperimentalLettuceCoroutinesApi
import io.lettuce.core.RedisNoScriptException
import io.lettuce.core.ScriptOutputType
import io.lettuce.core.api.coroutines.RedisScriptingCoroutinesCommands
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.impl.annotations.MockK
import io.qalipsis.test.coroutines.TestDispatcherProvider
import io.qalipsis.test.mockk.WithMockk
import io.qalipsis.test.mockk.coVerifyOnce
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.delay
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.extension.RegisterExtension

@OptIn(ExperimentalLettuceCoroutinesApi::class)
@WithMockk
internal class RedisScriptTest {

    @RegisterExtension
    @JvmField
    val testDispatcherProvider = TestDispatcherProvider()

    @MockK
    private lateinit var scriptingCommands: RedisScriptingCoroutinesCommands<String, String>

    /**
     * Whether the simulated Redis knows the script.
     */
    private var loaded = false

    @BeforeEach
    fun setUp() {
        coEvery { scriptingCommands.scriptLoad(any<ByteArray>()) } coAnswers {
            delay(ROUND_TRIP_MS)
            loaded = true
            SHA
        }
        coEvery {
            scriptingCommands.evalsha<List<Any?>>(SHA, ScriptOutputType.MULTI, arrayOf("key"), "argument")
        } coAnswers {
            val known = loaded
            delay(ROUND_TRIP_MS)
            if (known) listOf("result") else throw RedisNoScriptException("NOSCRIPT")
        }
    }

    @Test
    internal fun `given a script never loaded when many callers execute it then it is loaded once`() =
        testDispatcherProvider.runTest {
            // given
            val script = RedisScript(scriptingCommands, SCRIPT)

            // when
            val results = (1..CALLERS).map { async { script.execute(listOf("key"), "argument") } }.awaitAll()

            // then
            assertThat(results).hasSize(CALLERS)
            assertThat(results.toSet()).containsOnly(listOf("result"))
            coVerifyOnce { scriptingCommands.scriptLoad(any<ByteArray>()) }
        }

    @Test
    internal fun `given a script lost by Redis when many callers execute it then it is loaded again once`() =
        testDispatcherProvider.runTest {
            // given
            val script = RedisScript(scriptingCommands, SCRIPT)
            script.execute(listOf("key"), "argument")
            loaded = false

            // when
            val results = (1..CALLERS).map { async { script.execute(listOf("key"), "argument") } }.awaitAll()

            // then
            assertThat(results.toSet()).isEqualTo(setOf(listOf<Any?>("result")))
            coVerify(exactly = 2) { scriptingCommands.scriptLoad(any<ByteArray>()) }
        }

    private companion object {

        const val SCRIPT = "/redis/minion-final-completion.lua"

        const val SHA = "the-sha"

        const val CALLERS = 100

        const val ROUND_TRIP_MS = 10L
    }
}
