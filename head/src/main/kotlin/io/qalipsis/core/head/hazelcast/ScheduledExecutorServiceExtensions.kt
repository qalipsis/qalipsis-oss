/*
 * QALIPSIS
 * Copyright (C) 2024 AERIS IT Solutions GmbH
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

package io.qalipsis.core.head.hazelcast

import com.hazelcast.scheduledexecutor.IScheduledExecutorService
import com.hazelcast.scheduledexecutor.StaleTaskException
import mu.KotlinLogging

private val log = KotlinLogging.logger { }

/**
 * Disposes the tasks of the cluster that were already executed.
 *
 * Hazelcast keeps the executed tasks until they are disposed and counts them against the capacity of the scheduled
 * executor, which refuses any new task once that capacity is reached.
 */
internal fun IScheduledExecutorService.disposeExecutedTasks() {
    getAllScheduledFutures<Any?>().values.asSequence().flatten().forEach { future ->
        try {
            if (future.isDone) {
                future.dispose()
            }
        } catch (e: StaleTaskException) {
            log.trace { "The task ${future.handler.toUrn()} was already disposed by another member" }
        }
    }
}
