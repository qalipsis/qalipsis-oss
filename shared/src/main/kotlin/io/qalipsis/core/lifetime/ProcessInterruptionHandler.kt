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

package io.qalipsis.core.lifetime

import io.micronaut.core.order.Ordered

/**
 * Service to notify when the QALIPSIS process is interrupted by the operating system (Ctrl+C / SIGINT, SIGTERM...)
 * while it is still executing, in order to properly end the pending operations before the process exits.
 *
 * When at least one [ProcessInterruptionHandler] is active, the process does not exit right after the interruption:
 * once all the handlers were notified, it waits, within a bounded time, until its regular execution ends:
 * [ProcessBlocker]s released, [ProcessExitCodeSupplier]s consulted and application context closed.
 *
 * @author Eric Jessé
 */
interface ProcessInterruptionHandler : Ordered {

    /**
     * Starts the interruption of the pending operations, so that the [ProcessBlocker]s are released as soon as
     * the operations are properly ended.
     */
    suspend fun interrupt()
}
