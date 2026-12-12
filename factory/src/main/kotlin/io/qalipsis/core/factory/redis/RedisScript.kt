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

import io.lettuce.core.ExperimentalLettuceCoroutinesApi
import io.lettuce.core.RedisNoScriptException
import io.lettuce.core.ScriptOutputType
import io.lettuce.core.api.coroutines.RedisScriptingCoroutinesCommands
import io.qalipsis.core.redis.RedisUtils
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * Lua script loaded from the resource [path], executed by its SHA and loaded again when unknown to Redis, for
 * example after a restart of Redis or on a new node of a cluster.
 *
 * @author Eric Jessé
 */
@OptIn(ExperimentalLettuceCoroutinesApi::class)
internal class RedisScript(
    private val scriptingCommands: RedisScriptingCoroutinesCommands<String, String>,
    path: String,
) {

    /**
     * Source of the script.
     */
    private val source = RedisUtils.loadScript(path)

    /**
     * Latest load of the script into Redis, null until the first one.
     */
    @Volatile
    private var latestLoad: Load? = null

    private val loadMutex = Mutex()

    /**
     * Executes the script on [keys] with [arguments], and returns its result as a list.
     */
    suspend fun execute(keys: List<String>, vararg arguments: String): List<Any?> {
        val load = latestLoad ?: loadAfter(null)
        return try {
            evaluate(load, keys, arguments)
        } catch (e: RedisNoScriptException) {
            evaluate(loadAfter(load), keys, arguments)
        }
    }

    /**
     * Loads the script into Redis, unless another caller did it since [previous]: the concurrent callers share a
     * single load, because each one costs a round trip to Redis.
     */
    private suspend fun loadAfter(previous: Load?): Load = loadMutex.withLock {
        // The instances are compared, because the SHA is the same after each load.
        latestLoad?.takeIf { it !== previous }
            ?: Load(scriptingCommands.scriptLoad(source)!!).also { latestLoad = it }
    }

    /**
     * Executes the script identified by the SHA of [load].
     */
    private suspend fun evaluate(load: Load, keys: List<String>, arguments: Array<out String>): List<Any?> =
        scriptingCommands.evalsha<List<Any?>>(load.sha, ScriptOutputType.MULTI, keys.toTypedArray(), *arguments)!!

    /**
     * Load of the script into Redis, with the [sha] to execute it.
     */
    private class Load(val sha: String)
}
