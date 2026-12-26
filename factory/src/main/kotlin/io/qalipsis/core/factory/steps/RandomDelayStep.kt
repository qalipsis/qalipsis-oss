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

package io.qalipsis.core.factory.steps

import io.qalipsis.api.context.StepContext
import io.qalipsis.api.context.StepName
import io.qalipsis.api.steps.AbstractStep
import kotlinx.coroutines.delay
import java.time.Duration
import java.util.concurrent.ThreadLocalRandom

/**
 * Step pausing each execution for a random duration between [minDuration] and [maxDuration], both inclusive,
 * with a precision of one millisecond.
 *
 * [ThreadLocalRandom] provides a generator seeded once per thread, free of contention between the concurrent minions.
 *
 * @author Eric Jessé
 */
class RandomDelayStep<I>(
    id: StepName,
    minDuration: Duration,
    maxDuration: Duration
) : AbstractStep<I, I>(id, null) {

    private val minMillis = minDuration.toMillis()

    private val maxMillisExclusive = maxDuration.toMillis() + 1

    override suspend fun execute(context: StepContext<I, I>) {
        delay(ThreadLocalRandom.current().nextLong(minMillis, maxMillisExclusive))
        context.send(context.receive())
    }
}
